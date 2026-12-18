package com.tradewind.ch14;

/** Reason is for logs and tests only; the HTTP layer should return a uniform 401 to the caller. */
public class JwtException extends RuntimeException {
    public JwtException(String message) { super(message); }
}
