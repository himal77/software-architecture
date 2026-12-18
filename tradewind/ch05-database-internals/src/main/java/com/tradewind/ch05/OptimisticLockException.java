package com.tradewind.ch05;

/** The row changed since it was read: re-read and retry, never overwrite. */
public class OptimisticLockException extends RuntimeException {
    public OptimisticLockException(long walletId, long expectedVersion) {
        super("Wallet " + walletId + " is no longer at version " + expectedVersion);
    }
}
