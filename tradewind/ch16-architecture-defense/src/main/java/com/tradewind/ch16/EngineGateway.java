package com.tradewind.ch16;

import com.tradewind.ch15.Event;
import com.tradewind.ch15.Order;

import java.util.List;
import java.util.OptionalLong;

/**
 * The boundary between the platform and the matching engine. It is the seam where a real deployment would put a
 * network call (and where the tests inject failures). Everything that crosses it is a Chapter 15 type: the platform
 * adapts its own request model to these at ONE place.
 */
public interface EngineGateway {
    /** @param traceparent W3C traceparent of the calling span, so the engine's work joins the same trace. */
    List<Event> submit(String symbol, Order order, String traceparent);

    List<Event> cancel(String symbol, long orderId, String traceparent);

    OptionalLong remaining(String symbol, long orderId);
}
