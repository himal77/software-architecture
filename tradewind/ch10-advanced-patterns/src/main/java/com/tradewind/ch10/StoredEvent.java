package com.tradewind.ch10;

/** A decoded event plus its position. {@code version} is the 1-based position inside its stream. */
public record StoredEvent(String streamId, long version, WalletEvent event) {}
