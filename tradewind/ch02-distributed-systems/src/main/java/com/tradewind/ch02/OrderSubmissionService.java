package com.tradewind.ch02;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Platform feature: reliable order submission. POST /orders with an Idempotency-Key.
 * Retries are absorbed by the IdempotencyStore; the order row and its OrderAccepted event are written together
 * (the synchronized block stands in for ONE database transaction) so there is no state where the order exists
 * but the event can never be published, or vice versa.
 */
public class OrderSubmissionService {

    public record Receipt(UUID orderId, String status) { }

    private final IdempotencyStore idempotency;
    private final OutboxStore outbox;
    private final Map<UUID, Order> orders = new LinkedHashMap<>();
    private final Object tx = new Object();

    public OrderSubmissionService(IdempotencyStore idempotency, OutboxStore outbox) {
        this.idempotency = idempotency;
        this.outbox = outbox;
    }

    public Receipt submit(String idempotencyKey, Order order) {
        // The fingerprint covers the business fields of the request body. createdAt is excluded on purpose:
        // it is a transport detail, and a retry that re-stamps it is still the same request.
        return idempotency.execute(idempotencyKey, fingerprint(order), () -> {
            synchronized (tx) {
                orders.put(order.id(), order);
                outbox.append("evt-" + order.id(), "OrderAccepted",
                        order.symbol() + ":" + order.side() + ":" + order.quantity());
            }
            return new Receipt(order.id(), "ACCEPTED");
        });
    }

    public int storedOrders() {
        synchronized (tx) {
            return orders.size();
        }
    }

    static String fingerprint(Order o) {
        return o.id() + "|" + o.accountId() + "|" + o.symbol() + "|" + o.side() + "|" + o.quantity() + "|" + o.limitPrice();
    }
}
