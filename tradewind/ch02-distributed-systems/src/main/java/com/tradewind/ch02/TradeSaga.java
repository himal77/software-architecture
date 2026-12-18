package com.tradewind.ch02;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The Tradewind buy flow as a saga: reserve funds -> place order -> settle.
 * Each downstream service is idempotent on the saga id (the reference), so a step re-run after an
 * orchestrator crash is harmless. The fakes below stand in for three separate services with separate databases,
 * which is exactly why one @Transactional cannot cover them.
 */
public final class TradeSaga {

    private TradeSaga() { }

    /** Wallet service. Reserving is idempotent per reference; reserving moves money from available to held. */
    public static class Wallet {
        private Money balance;
        private final Map<String, Money> reservations = new HashMap<>();
        private final Map<String, Money> settled = new HashMap<>();
        public boolean failSettle;

        public Wallet(Money balance) {
            this.balance = balance;
        }

        public synchronized void reserve(String ref, Money amount) {
            if (reservations.containsKey(ref) || settled.containsKey(ref)) return;   // idempotent
            if (available().plus(amount.times(-1)).isNegative()) {
                throw new IllegalStateException("insufficient funds");
            }
            reservations.put(ref, amount);
        }

        public synchronized void release(String ref) {
            reservations.remove(ref);                                                // idempotent
        }

        public synchronized void settle(String ref) {
            if (failSettle) throw new IllegalStateException("settlement system down");
            Money held = reservations.remove(ref);
            if (held != null) {
                balance = balance.plus(held.times(-1));
                settled.put(ref, held);
            }
        }

        public synchronized Money available() {
            Money held = new Money(java.math.BigDecimal.ZERO, balance.currency());
            for (Money m : reservations.values()) held = held.plus(m);
            return balance.plus(held.times(-1));
        }

        public synchronized Money balance() {
            return balance;
        }

        public synchronized int reservationCount() {
            return reservations.size();
        }
    }

    /** Exchange / matching-engine gateway. Placing is idempotent per reference. */
    public static class Exchange {
        private final java.util.Set<String> open = new java.util.LinkedHashSet<>();
        public boolean rejectOrders;

        public synchronized void place(String ref) {
            if (rejectOrders) throw new IllegalStateException("exchange rejected order");
            open.add(ref);
        }

        public synchronized void cancel(String ref) {
            open.remove(ref);
        }

        public synchronized boolean hasOpenOrder(String ref) {
            return open.contains(ref);
        }
    }

    public static List<SagaStep> steps(Wallet wallet, Exchange exchange, Order order) {
        return List.of(
                SagaStep.of("reserve-funds",
                        id -> wallet.reserve(id, order.notional()),
                        wallet::release),
                SagaStep.of("place-order",
                        exchange::place,
                        exchange::cancel),
                // Last step: if it fails nothing completed after it, and once it succeeds the saga is done,
                // so there is never a reason to compensate it.
                SagaStep.of("settle",
                        wallet::settle,
                        id -> { }));
    }
}
