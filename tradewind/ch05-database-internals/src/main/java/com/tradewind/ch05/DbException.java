package com.tradewind.ch05;

import java.sql.SQLException;

/**
 * Unchecked wrapper that keeps the SQLSTATE. Unchecked on purpose: with Spring a CHECKED exception does not
 * roll back by default (Day 23 pitfall), so a domain/DB error must be a RuntimeException to mean "abort".
 */
public class DbException extends RuntimeException {

    public static final String SERIALIZATION_FAILURE = "40001";
    public static final String DEADLOCK_DETECTED = "40P01";
    public static final String LOCK_NOT_AVAILABLE = "55P03";
    public static final String CHECK_VIOLATION = "23514";

    private final String sqlState;

    public DbException(SQLException cause) {
        super(cause.getMessage(), cause);
        this.sqlState = cause.getSQLState();
    }

    public String sqlState() {
        return sqlState;
    }

    /** 40001 (serialization failure) and 40P01 (deadlock victim) both mean: nothing was wrong with your request, run it again. */
    public boolean isRetryable() {
        return SERIALIZATION_FAILURE.equals(sqlState) || DEADLOCK_DETECTED.equals(sqlState);
    }
}
