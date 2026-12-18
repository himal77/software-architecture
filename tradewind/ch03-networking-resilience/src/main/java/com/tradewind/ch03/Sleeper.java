package com.tradewind.ch03;

import java.time.Duration;

/** Seam for waiting between retries: production uses Thread.sleep, tests record the delay and return instantly. */
@FunctionalInterface
public interface Sleeper {
    void sleep(Duration d);

    static Sleeper threadSleep() {
        return d -> {
            try {
                Thread.sleep(d.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted while backing off", e);
            }
        };
    }
}
