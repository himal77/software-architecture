package com.tradewind.ch08;

/** Failing loudly beats routing to a dead instance: the caller can shed load or return 503. */
public class NoHealthyBackendException extends RuntimeException {
    public NoHealthyBackendException() { super("no healthy backend available"); }
}
