package com.tradewind.ch04;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Application logic behind the public Order API: idempotent placement, owner-scoped reads,
 * cursor pagination, and event publication. Clock, id generator and event sink are injected so every
 * behaviour is deterministic under test.
 */
public class OrderService {

    public static final Duration IDEMPOTENCY_TTL = Duration.ofHours(24);
    public static final int DEFAULT_LIMIT = 20;
    public static final int MAX_LIMIT = 100;

    /** replayed == true means the stored response was returned and nothing was executed. */
    public record Placed(Order order, boolean replayed) {
    }

    private record Stored(OrderRequest request, Order order, Instant storedAt) {
    }

    private final OrderRepository repository;
    private final Clock clock;
    private final Supplier<UUID> idGenerator;
    private final Consumer<CloudEvent> eventSink;
    private final Supplier<String> eventIds;

    // Key = ownerId + ":" + Idempotency-Key. Scoping by owner matters: with a global key space,
    // user B could send user A's key and be handed A's order back, an object-level authorization leak.
    private final ConcurrentHashMap<String, Stored> idempotencyStore = new ConcurrentHashMap<>();

    public OrderService(OrderRepository repository, Clock clock, Supplier<UUID> idGenerator,
                        Consumer<CloudEvent> eventSink, Supplier<String> eventIds) {
        this.repository = repository;
        this.clock = clock;
        this.idGenerator = idGenerator;
        this.eventSink = eventSink;
        this.eventIds = eventIds;
    }

    public Placed place(String ownerId, String idempotencyKey, OrderRequest request) {
        String storeKey = ownerId + ":" + idempotencyKey;
        boolean[] replayed = {false};

        // compute() is atomic per key: two concurrent retries of the same request cannot both
        // pass a "does the key exist?" check and create two orders (classic check-then-act race).
        Stored stored = idempotencyStore.compute(storeKey, (k, existing) -> {
            Instant now = clock.instant();
            if (existing != null && existing.storedAt().plus(IDEMPOTENCY_TTL).isAfter(now)) {
                // Same key, different payload is a client bug, not a retry. Silently returning the old
                // order would hide it; executing the new one would break the idempotency promise.
                if (!existing.request().equals(request)) throw new IdempotencyConflictException(idempotencyKey);
                replayed[0] = true;
                return existing;
            }
            Order order = new Order(repository.nextSeq(), idGenerator.get(), ownerId, request.symbol(),
                    request.side(), request.quantity(), request.limitPrice(), "ACCEPTED", now);
            repository.save(order);
            eventSink.accept(CloudEvent.orderPlaced(order, eventIds));
            return new Stored(request, order, now);
        });
        return new Placed(stored.order(), replayed[0]);
    }

    /** BOLA guard: "not yours" and "does not exist" are deliberately indistinguishable. */
    public Order get(String ownerId, UUID id) {
        return repository.findById(id)
                .filter(o -> o.ownerId().equals(ownerId))
                .orElseThrow(() -> new OrderNotFoundException(id));
    }

    public Page<OrderResponse> list(String ownerId, String cursor, Integer requestedLimit) {
        int limit = requestedLimit == null ? DEFAULT_LIMIT : Math.max(1, Math.min(requestedLimit, MAX_LIMIT));
        Long before = cursor == null ? null : PageCursor.decode(cursor);
        // Fetch one extra row: that is how we know whether a next page exists without a COUNT(*).
        List<Order> rows = repository.pageBefore(ownerId, before, limit + 1);
        boolean hasMore = rows.size() > limit;
        List<Order> pageRows = hasMore ? rows.subList(0, limit) : rows;
        String next = hasMore ? PageCursor.encode(pageRows.get(pageRows.size() - 1).seq()) : null;
        return new Page<>(pageRows.stream().map(Order::toResponse).toList(), next);
    }

    public static class IdempotencyConflictException extends RuntimeException {
        public IdempotencyConflictException(String key) {
            super("Idempotency-Key '" + key + "' was already used with a different request body");
        }
    }

    public static class OrderNotFoundException extends RuntimeException {
        public OrderNotFoundException(UUID id) {
            super("Order " + id + " was not found");
        }
    }
}
