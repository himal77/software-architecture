package com.tradewind.ch07;

/**
 * One entry in a partition. (partition, offset) is its permanent address: offsets are never reused or
 * rewritten, which is what makes "resume from offset N" and replay possible at all.
 */
public record LogRecord<V>(int partition, long offset, String key, V value) {}
