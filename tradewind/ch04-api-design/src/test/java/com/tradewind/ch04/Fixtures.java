package com.tradewind.ch04;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/** Deterministic building blocks: mutable clock, predictable ids, captured events. */
final class Fixtures {

    private Fixtures() {
    }

    static final class MutableClock extends Clock {
        private volatile Instant now;

        MutableClock(Instant start) {
            this.now = start;
        }

        void advanceSeconds(long s) {
            now = now.plusSeconds(s);
        }

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    static Supplier<UUID> sequentialUuids() {
        AtomicLong n = new AtomicLong();
        return () -> new UUID(0, n.incrementAndGet());
    }

    static final class Env {
        final MutableClock clock = new MutableClock(Instant.parse("2026-01-15T10:00:00Z"));
        final OrderRepository repository = new OrderRepository();
        final List<CloudEvent> events = Collections.synchronizedList(new ArrayList<>());
        final OrderService service;

        Env() {
            AtomicLong evt = new AtomicLong();
            service = new OrderService(repository, clock, sequentialUuids(), events::add,
                    () -> "evt-" + evt.incrementAndGet());
        }
    }

    static OrderRequest buy(String symbol, long qty, String price) {
        return new OrderRequest(symbol, Order.Side.BUY, qty, new BigDecimal(price));
    }
}
