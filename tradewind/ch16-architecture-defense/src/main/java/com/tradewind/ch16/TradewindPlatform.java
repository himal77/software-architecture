package com.tradewind.ch16;

import com.tradewind.ch02.ConflictingIdempotencyKeyException;
import com.tradewind.ch02.IdempotencyStore;
import com.tradewind.ch02.Money;
import com.tradewind.ch02.OrderSubmissionService;
import com.tradewind.ch03.Deadline;
import com.tradewind.ch03.Exceptions.BulkheadFullException;
import com.tradewind.ch03.Exceptions.CallTimeoutException;
import com.tradewind.ch03.Exceptions.CircuitOpenException;
import com.tradewind.ch03.Exceptions.DeadlineExceededException;
import com.tradewind.ch03.Exceptions.RateLimitedException;
import com.tradewind.ch03.Exceptions.TransientException;
import com.tradewind.ch03.ResilientCall;
import com.tradewind.ch12.CorrelationContext;
import com.tradewind.ch12.MetricsRegistry;
import com.tradewind.ch12.TraceContext;
import com.tradewind.ch14.AccessPolicy;
import com.tradewind.ch14.AccessPolicy.Decision;
import com.tradewind.ch14.AccessPolicy.OrderRef;
import com.tradewind.ch14.AccessPolicy.Principal;
import com.tradewind.ch14.JwtException;
import com.tradewind.ch14.JwtService;
import com.tradewind.ch15.Event;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.random.RandomGenerator;

/**
 * The capstone facade. One request flows through five boundaries, each owned by a different chapter:
 * <pre>
 *   JWT verify (ch14) -> scope + ownership (ch14) -> idempotent submit (ch02)
 *        -> engine behind bulkhead/limiter/breaker/retry (ch03 -> ch15) -> metrics + trace (ch12)
 * </pre>
 * The facade owns NO business rules of its own: it wires and translates. Chapter types never leak out of it
 * (callers see only the records declared here) and each chapter's {@code Order}/{@code Money} is adapted at the edge.
 */
public final class TradewindPlatform {

    public enum Side { BUY, SELL }

    public enum Reason {
        UNAUTHENTICATED, FORBIDDEN, NOT_FOUND, INVALID_REQUEST, IDEMPOTENCY_CONFLICT, RATE_LIMITED, DEGRADED
    }

    /** All failures leave the facade as this one type: a stable reason, plus the trace id for support. */
    public static final class PlatformException extends RuntimeException {
        private final Reason reason;
        private final String traceId;

        PlatformException(Reason reason, String message, String traceId, Throwable cause) {
            super(message, cause);
            this.reason = reason;
            this.traceId = traceId;
        }

        public Reason reason() { return reason; }
        public String traceId() { return traceId; }
    }

    /** Price is in minor units (cents) of EUR so the wire model never carries a floating point number. */
    public record SubmitRequest(String accountId, String symbol, Side side, long quantity, long limitPriceMinor) { }

    public record Fill(long price, long quantity) { }

    public record OrderResult(UUID orderId, String status, long filledQuantity, List<Fill> fills, String traceId) { }

    public record OrderView(UUID orderId, String ownerId, String symbol, Side side, long quantity,
                            long remaining, String status) { }

    public record SpanRecord(String name, String traceId, String spanId, String parentSpanId) { }

    private static final class OrderRecord {
        final UUID id;
        final String ownerId;
        final String symbol;
        final Side side;
        final long quantity;
        final long engineId;
        volatile boolean cancelled;
        volatile boolean rejected;

        OrderRecord(UUID id, String ownerId, String symbol, Side side, long quantity, long engineId) {
            this.id = id;
            this.ownerId = ownerId;
            this.symbol = symbol;
            this.side = side;
            this.quantity = quantity;
            this.engineId = engineId;
        }
    }

    private static final double[] LATENCY_BUCKETS_MS = {1, 5, 10, 25, 50, 100, 250, 500, 1000};

    private final JwtService jwt;
    private final AccessPolicy policy;
    private final IdempotencyStore idempotency;
    private final OrderSubmissionService orders;
    private final EngineGateway engine;
    private final ResilientCall resilience;
    private final MetricsRegistry metrics;
    private final Clock clock;
    private final RandomGenerator random;
    private final Duration requestBudget;

    private final Map<UUID, OrderRecord> registry = new ConcurrentHashMap<>();
    private final AtomicLong engineIds = new AtomicLong();
    private final List<SpanRecord> spans = new CopyOnWriteArrayList<>();

    public TradewindPlatform(JwtService jwt, AccessPolicy policy, IdempotencyStore idempotency,
                             OrderSubmissionService orders, EngineGateway engine, ResilientCall resilience,
                             MetricsRegistry metrics, Clock clock, RandomGenerator random, Duration requestBudget) {
        this.jwt = jwt;
        this.policy = policy;
        this.idempotency = idempotency;
        this.orders = orders;
        this.engine = engine;
        this.resilience = resilience;
        this.metrics = metrics;
        this.clock = clock;
        this.random = random;
        this.requestBudget = requestBudget;
    }

    // ------------------------------------------------------------------ use cases

    /**
     * @param authorization  the raw {@code Authorization} header ("Bearer ...")
     * @param idempotencyKey the {@code Idempotency-Key} header; the same key replays the first result
     * @param traceparent    optional W3C trace header; a new trace is started when absent or malformed
     */
    public OrderResult submit(String authorization, String idempotencyKey, SubmitRequest req, String traceparent) {
        return handle("submit", traceparent, trace -> {
            Principal p = authenticate(authorization);                       // 1. who are you? (nothing else runs first)
            authorize(policy.canPlaceOrder(p, req.accountId()));             // 2. scope + ownership of the account
            if (idempotencyKey == null || idempotencyKey.isBlank()) {
                throw new IllegalArgumentException("Idempotency-Key header is required");
            }
            String scopedKey = p.userId() + ":" + idempotencyKey;            // keys are per user: no cross-tenant replay
            UUID orderId = UUID.nameUUIDFromBytes(scopedKey.getBytes(StandardCharsets.UTF_8));
            var domain = toDomain(orderId, req);                             // validates; adapts the ch02 types
            String fingerprint = orderId + "|" + req;
            return idempotency.execute(scopedKey, fingerprint, () -> place(domain, req, trace));   // 3. exactly once
        });
    }

    public OrderView getOrder(String authorization, UUID orderId, String traceparent) {
        return handle("get_order", traceparent, trace -> {
            Principal p = authenticate(authorization);
            OrderRecord rec = find(orderId);
            authorize(policy.canReadOrder(p, new OrderRef(orderId.toString(), rec.ownerId)));
            return view(rec, trace);
        });
    }

    public OrderView cancel(String authorization, UUID orderId, String traceparent) {
        return handle("cancel", traceparent, trace -> {
            Principal p = authenticate(authorization);
            OrderRecord rec = find(orderId);
            authorize(policy.canPlaceOrder(p, rec.ownerId));                 // only the owner, with write scope
            List<Event> events = callEngine(trace, "engine.cancel",
                    tp -> engine.cancel(rec.symbol, rec.engineId, tp));
            if (events.stream().anyMatch(e -> e instanceof Event.Cancelled)) {
                rec.cancelled = true;
            } else if (!rec.cancelled) {
                throw new IllegalArgumentException("order is not cancellable (already filled or unknown to the engine)");
            }
            return view(rec, trace);
        });
    }

    // ------------------------------------------------------------------ observability read side

    // Metrics are read from the MetricsRegistry the caller injected: the facade does not hand chapter types back out.
    public List<SpanRecord> spans() { return List.copyOf(spans); }

    // ------------------------------------------------------------------ internals

    private OrderResult place(com.tradewind.ch02.Order domain, SubmitRequest req, TraceContext trace) {
        orders.submit(domain.id().toString(), domain);                       // durable accept + outbox event (ch02)
        OrderRecord rec = registry.computeIfAbsent(domain.id(), id -> new OrderRecord(
                id, req.accountId(), req.symbol(), req.side(), req.quantity(), engineIds.incrementAndGet()));

        var engineOrder = new com.tradewind.ch15.Order(rec.engineId,
                req.side() == Side.BUY ? com.tradewind.ch15.Order.Side.BUY : com.tradewind.ch15.Order.Side.SELL,
                com.tradewind.ch15.Order.Type.LIMIT, com.tradewind.ch15.Order.TimeInForce.GTC,
                req.limitPriceMinor(), req.quantity());
        List<Event> events = callEngine(trace, "engine.submit", tp -> engine.submit(req.symbol(), engineOrder, tp));

        List<Fill> fills = new ArrayList<>();
        for (Event e : events) {
            if (e instanceof Event.TradeEvent t && t.takerId() == rec.engineId) fills.add(new Fill(t.price(), t.quantity()));
            if (e instanceof Event.Rejected r && r.orderId() == rec.engineId) rec.rejected = true;
        }
        long filled = fills.stream().mapToLong(Fill::quantity).sum();
        String status = rec.rejected ? "REJECTED"
                : filled == req.quantity() ? "FILLED"
                : filled > 0 ? "PARTIALLY_FILLED" : "RESTING";
        return new OrderResult(domain.id(), status, filled, List.copyOf(fills), trace.traceId());
    }

    /** Every engine call goes through the full ch03 stack and gets its own child span in the same trace. */
    private <T> T callEngine(TraceContext trace, String spanName, Function<String, T> call) {
        TraceContext span = trace.child(random);
        spans.add(new SpanRecord(spanName, span.traceId(), span.spanId(), trace.spanId()));
        Deadline deadline = Deadline.after(clock, requestBudget);
        return resilience.call(deadline, perAttemptTimeout -> call.apply(span.format()));
    }

    private OrderView view(OrderRecord rec, TraceContext trace) {
        OptionalLong remaining = callEngine(trace, "engine.remaining",
                tp -> engine.remaining(rec.symbol, rec.engineId));
        long rem = remaining.orElse(0);
        String status;
        if (rec.cancelled) status = "CANCELLED";
        else if (rec.rejected) status = "REJECTED";
        else if (remaining.isEmpty()) status = "FILLED";
        else status = rem < rec.quantity ? "PARTIALLY_FILLED" : "RESTING";
        return new OrderView(rec.id, rec.ownerId, rec.symbol, rec.side, rec.quantity, rem, status);
    }

    private OrderRecord find(UUID orderId) {
        OrderRecord rec = registry.get(orderId);
        if (rec == null) throw new OrderNotFoundException("no such order");
        return rec;
    }

    private Principal authenticate(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            throw new JwtException("missing bearer token");
        }
        return Principal.from(jwt.verify(authorization.substring("Bearer ".length()).trim()));
    }

    private void authorize(Decision d) {
        if (!d.allowed()) throw new ForbiddenException(d.reason());
    }

    private com.tradewind.ch02.Order toDomain(UUID orderId, SubmitRequest req) {
        if (req == null || req.side() == null) throw new IllegalArgumentException("request and side are required");
        Money price = Money.of(BigDecimal.valueOf(req.limitPriceMinor(), 2).toPlainString(), "EUR");
        return new com.tradewind.ch02.Order(orderId, req.accountId(), req.symbol(),
                com.tradewind.ch02.Order.Side.valueOf(req.side().name()), req.quantity(), price, clock.instant());
    }

    /** The single place where requests are timed, counted, traced and where every exception is translated. */
    private <T> T handle(String op, String traceparent, Function<TraceContext, T> body) {
        Instant start = clock.instant();
        TraceContext incoming = TraceContext.parse(traceparent).orElse(null);
        TraceContext trace = incoming == null ? TraceContext.newRoot(random, true) : incoming.child(random);
        spans.add(new SpanRecord("http." + op, trace.traceId(), trace.spanId(), incoming == null ? null : incoming.spanId()));
        String outcome = "ok";
        try (var ignored = CorrelationContext.open(trace.traceId(), trace.traceId())) {
            return body.apply(trace);
        } catch (RuntimeException e) {
            PlatformException pe = translate(e, trace.traceId());
            outcome = "rejected";
            metrics.counter("tradewind_rejections_total", "Requests rejected, by stable reason",
                    Map.of("op", op, "reason", pe.reason().name())).inc();
            throw pe;
        } finally {
            double ms = Duration.between(start, clock.instant()).toNanos() / 1_000_000.0;
            metrics.histogram("tradewind_request_duration_ms", "Request latency in milliseconds",
                    Map.of("op", op), LATENCY_BUCKETS_MS).observe(ms);
            metrics.counter("tradewind_requests_total", "Requests handled, by outcome",
                    Map.of("op", op, "outcome", outcome)).inc();
        }
    }

    private static PlatformException translate(RuntimeException e, String traceId) {
        if (e instanceof PlatformException pe) return pe;
        Reason r;
        if (e instanceof JwtException) r = Reason.UNAUTHENTICATED;
        else if (e instanceof ForbiddenException) r = Reason.FORBIDDEN;
        else if (e instanceof OrderNotFoundException) r = Reason.NOT_FOUND;
        else if (e instanceof ConflictingIdempotencyKeyException) r = Reason.IDEMPOTENCY_CONFLICT;
        else if (e instanceof RateLimitedException) r = Reason.RATE_LIMITED;
        else if (e instanceof CircuitOpenException || e instanceof BulkheadFullException
                || e instanceof TransientException || e instanceof CallTimeoutException
                || e instanceof DeadlineExceededException) r = Reason.DEGRADED;
        else if (e instanceof IllegalArgumentException) r = Reason.INVALID_REQUEST;
        else throw e;                                                        // a bug must stay loud, not become a 4xx
        String msg = r == Reason.DEGRADED
                ? "matching engine unavailable, try again later (" + e.getMessage() + ")"
                : e.getMessage();
        return new PlatformException(r, msg, traceId, e);
    }

    private static final class ForbiddenException extends RuntimeException {
        ForbiddenException(String why) { super(why); }
    }

    private static final class OrderNotFoundException extends RuntimeException {
        OrderNotFoundException(String m) { super(m); }
    }
}
