package com.tradewind.ch12;

import java.util.concurrent.atomic.LongAdder;

/** Monotonic counter. It only goes up: rates are computed by the backend, so a restart (reset to 0) is detectable. */
public final class Counter {
    private final LongAdder value = new LongAdder(); // LongAdder: low contention on hot request paths

    public void inc() { value.increment(); }

    public void inc(long n) {
        // A counter that can decrease breaks rate() maths; use a Gauge for values that go both ways.
        if (n < 0) throw new IllegalArgumentException("counter cannot decrease");
        value.add(n);
    }

    public long value() { return value.sum(); }
}
