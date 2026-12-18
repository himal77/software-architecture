package com.tradewind.ch05;

import java.sql.Connection;
import java.sql.SQLException;

/** Source of fresh JDBC connections. Every transaction gets its own, so concurrency is real. */
@FunctionalInterface
public interface Db {
    Connection open() throws SQLException;
}
