package com.tradewind.ch16;

import com.tradewind.ch02.IdempotencyStore;
import com.tradewind.ch02.OrderSubmissionService;
import com.tradewind.ch02.OutboxStore;
import com.tradewind.ch03.Bulkhead;
import com.tradewind.ch03.CircuitBreaker;
import com.tradewind.ch03.Exceptions.TransientException;
import com.tradewind.ch03.ResilientCall;
import com.tradewind.ch03.RetryPolicy;
import com.tradewind.ch03.TokenBucketRateLimiter;
import com.tradewind.ch12.MetricsRegistry;
import com.tradewind.ch14.AccessPolicy;
import com.tradewind.ch14.JwtService;
import com.tradewind.ch14.KeyRing;
import com.tradewind.ch15.Event;
import com.tradewind.ch15.Order;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.OptionalLong;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/** Wires a complete, deterministic Tradewind slice: no sleeps, a controllable clock, a breakable engine. */
final class TestWorld {

    /** Moves forward 1 ms every time it is read (so latencies are non-zero) and can be advanced explicitly. */
    static final class TickingClock extends Clock {
        private Instant now;

        TickingClock(Instant start) { this.now = start; }

        @Override public synchronized Instant instant() { now = now.plusMillis(1); return now; }
        synchronized void advance(Duration d) { now = now.plus(d); }
        @Override public ZoneId getZone() { return ZoneId.of("UTC"); }
        @Override public Clock withZone(ZoneId zone) { return this; }
    }

    /** Engine decorator that counts calls, records the trace header it received and can be switched to fail. */
    static final class FlakyEngine implements EngineGateway {
        final LocalEngineGateway delegate = new LocalEngineGateway();
        final AtomicInteger submitCalls = new AtomicInteger();
        final AtomicInteger cancelCalls = new AtomicInteger();
        final List<String> traceparents = new CopyOnWriteArrayList<>();
        volatile boolean failing;

        @Override
        public List<Event> submit(String symbol, Order order, String traceparent) {
            submitCalls.incrementAndGet();
            traceparents.add(traceparent);
            if (failing) throw new TransientException("engine down");
            return delegate.submit(symbol, order, traceparent);
        }

        @Override
        public List<Event> cancel(String symbol, long orderId, String traceparent) {
            cancelCalls.incrementAndGet();
            traceparents.add(traceparent);
            if (failing) throw new TransientException("engine down");
            return delegate.cancel(symbol, orderId, traceparent);
        }

        @Override
        public OptionalLong remaining(String symbol, long orderId) {
            if (failing) throw new TransientException("engine down");
            return delegate.remaining(symbol, orderId);
        }
    }

    static final Instant T0 = Instant.parse("2026-01-15T10:00:00Z");

    final TickingClock clock = new TickingClock(T0);
    final FlakyEngine engine = new FlakyEngine();
    final MetricsRegistry metrics = new MetricsRegistry(50);
    final IdempotencyStore idempotency = new IdempotencyStore(clock, Duration.ofHours(24));
    final OrderSubmissionService orders = new OrderSubmissionService(
            new IdempotencyStore(clock, Duration.ofHours(24)), new OutboxStore());
    final CircuitBreaker breaker;
    final JwtService jwt;
    final TradewindPlatform platform;

    TestWorld() {
        var ring = new KeyRing();
        byte[] secret = new byte[32];
        Arrays.fill(secret, (byte) 'k');
        ring.add("k1", secret);
        ring.activate("k1");
        jwt = new JwtService(ring, clock, "tradewind-auth", "tradewind-orders", Duration.ofSeconds(30), Duration.ofMinutes(15));

        breaker = new CircuitBreaker("engine", 3, Duration.ofSeconds(30), clock, ResilientCall.DOWNSTREAM_FAILURE);
        var retry = new RetryPolicy(2, Duration.ofMillis(10), Duration.ofMillis(50), new Random(1), d -> { },
                ResilientCall.DOWNSTREAM_FAILURE, null);
        var resilience = new ResilientCall(new Bulkhead("engine", 8), new TokenBucketRateLimiter(1000, 1000, clock),
                breaker, retry, Duration.ofMillis(200));

        platform = new TradewindPlatform(jwt, new AccessPolicy(), idempotency, orders, engine, resilience,
                metrics, clock, new Random(42), Duration.ofSeconds(2));
    }

    String bearer(String user) {
        return "Bearer " + jwt.issue(user, Set.of("orders:read", "orders:write"), Set.of("TRADER"));
    }

    String bearerWithRole(String user, String role) {
        return "Bearer " + jwt.issue(user, Set.of("orders:read"), Set.of(role));
    }

    static String forgedAlgNone(String user) {
        var enc = Base64.getUrlEncoder().withoutPadding();
        String header = enc.encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        long exp = T0.plusSeconds(600).getEpochSecond();
        String payload = enc.encodeToString(("{\"iss\":\"tradewind-auth\",\"sub\":\"" + user
                + "\",\"aud\":\"tradewind-orders\",\"exp\":" + exp + ",\"scope\":\"orders:read orders:write\"}")
                .getBytes(StandardCharsets.UTF_8));
        return "Bearer " + header + "." + payload + ".";
    }

    TradewindPlatform.SubmitRequest sell(String account, long qty, long price) {
        return new TradewindPlatform.SubmitRequest(account, "BTCEUR", TradewindPlatform.Side.SELL, qty, price);
    }

    TradewindPlatform.SubmitRequest buy(String account, long qty, long price) {
        return new TradewindPlatform.SubmitRequest(account, "BTCEUR", TradewindPlatform.Side.BUY, qty, price);
    }

    long counter(String name, String... labels) {
        var m = new java.util.LinkedHashMap<String, String>();
        for (int i = 0; i < labels.length; i += 2) m.put(labels[i], labels[i + 1]);
        return metrics.counter(name, "", m).value();
    }

}
