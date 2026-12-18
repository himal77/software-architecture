package com.tradewind.ch05;

public record OutboxMessage(long id, String aggregateId, String eventType, String payload) {
}
