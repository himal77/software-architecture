package com.tradewind.ch05;

/** Domain failure. A RuntimeException so a transaction template rolls back without extra configuration. */
public class InsufficientFundsException extends RuntimeException {
    public InsufficientFundsException(long walletId) {
        super("Wallet " + walletId + " has insufficient funds");
    }
}
