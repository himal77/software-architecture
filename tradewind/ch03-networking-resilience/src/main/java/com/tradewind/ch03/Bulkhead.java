package com.tradewind.ch03;

import com.tradewind.ch03.Exceptions.BulkheadFullException;

import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

/**
 * Caps concurrent calls to ONE dependency so a slow dependency can only ever consume its own compartment.
 * It rejects immediately when full instead of queueing: a queue in front of a slow service just converts
 * "slow" into "slow and out of memory". A semaphore is used rather than a dedicated thread pool because it is
 * cheaper and works with virtual threads; the trade-off is that it cannot interrupt a stuck call.
 */
public class Bulkhead {
    private final String name;
    private final Semaphore permits;

    public Bulkhead(String name, int maxConcurrent) {
        this.name = name;
        this.permits = new Semaphore(maxConcurrent);
    }

    public <T> T execute(Supplier<T> operation) {
        if (!permits.tryAcquire()) {
            throw new BulkheadFullException(name);
        }
        try {
            return operation.get();
        } finally {
            permits.release();        // always: a leaked permit permanently shrinks the compartment
        }
    }

    public int availablePermits() {
        return permits.availablePermits();
    }
}
