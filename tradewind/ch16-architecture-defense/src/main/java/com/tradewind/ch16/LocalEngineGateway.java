package com.tradewind.ch16;

import com.tradewind.ch15.Event;
import com.tradewind.ch15.MatchingEngine;
import com.tradewind.ch15.MatchingEngine.Command;
import com.tradewind.ch15.Order;
import com.tradewind.ch15.OrderBook;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-process engine: one {@link OrderBook} per symbol, every command applied under that book's lock. Each symbol
 * therefore has exactly one writer at a time (ADR 3), and the input log it keeps lets the book be rebuilt by
 * {@link MatchingEngine#replayBook} after a crash.
 */
public final class LocalEngineGateway implements EngineGateway {

    private final Map<String, OrderBook> books = new ConcurrentHashMap<>();
    private final Map<String, List<Command>> logs = new ConcurrentHashMap<>();

    @Override
    public List<Event> submit(String symbol, Order order, String traceparent) {
        OrderBook book = book(symbol);
        synchronized (book) {
            logs.get(symbol).add(new Command.New(order));
            return book.submit(order);
        }
    }

    @Override
    public List<Event> cancel(String symbol, long orderId, String traceparent) {
        OrderBook book = book(symbol);
        synchronized (book) {
            logs.get(symbol).add(new Command.Cancel(orderId));
            return book.cancel(orderId);
        }
    }

    @Override
    public OptionalLong remaining(String symbol, long orderId) {
        OrderBook book = book(symbol);
        synchronized (book) {
            return book.remaining(orderId);
        }
    }

    /** The input log: replaying it through {@link MatchingEngine#replayBook} must reproduce the live book. */
    public List<Command> commandLog(String symbol) {
        OrderBook book = book(symbol);
        synchronized (book) {
            return new ArrayList<>(logs.get(symbol));
        }
    }

    public OrderBook liveBook(String symbol) {
        return book(symbol);
    }

    private OrderBook book(String symbol) {
        logs.computeIfAbsent(symbol, s -> new ArrayList<>());
        return books.computeIfAbsent(symbol, OrderBook::new);
    }
}
