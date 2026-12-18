package com.tradewind.ch11;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Predicate;

/**
 * The service we put under chaos. The reliability contract is the part worth stating as an invariant:
 * once an order is ACCEPTED it is recorded first (so a crash after that point cannot lose it), and it ends
 * in exactly one terminal state, FILLED or REJECTED. Failing visibly is acceptable; vanishing is not.
 */
public final class ResilientOrderService {
    public enum Status { ACCEPTED, FILLED, REJECTED }

    private final Predicate<String> exchange; // true = filled; may throw when the exchange misbehaves
    private final RetryBudget budget;
    private final int maxAttempts;
    private final Map<String, Status> orders = new LinkedHashMap<>();

    public ResilientOrderService(Predicate<String> exchange, RetryBudget budget, int maxAttempts) {
        this.exchange = exchange;
        this.budget = budget;
        this.maxAttempts = maxAttempts;
    }

    public Status submit(String orderId) {
        orders.put(orderId, Status.ACCEPTED); // durable record BEFORE any risky call
        Status result;
        try {
            boolean filled = budget.execute(() -> exchange.test(orderId), maxAttempts);
            result = filled ? Status.FILLED : Status.REJECTED;
        } catch (RuntimeException e) {
            result = Status.REJECTED; // retries/budget exhausted: reject explicitly, never leave it dangling
        }
        orders.put(orderId, result);
        return result;
    }

    public Map<String, Status> orders() { return Map.copyOf(orders); }
}
