package com.tradewind.ch15;

import com.tradewind.ch15.Event.*;
import com.tradewind.ch15.L2Snapshot.Level;
import com.tradewind.ch15.Order.Side;
import com.tradewind.ch15.Order.TimeInForce;
import com.tradewind.ch15.Order.Type;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeMap;

/**
 * One symbol's limit order book with price-time priority. NOT thread-safe by design: it is owned by exactly
 * one thread (see {@link MatchingEngine}).
 *
 * Data structure choice: a sorted map of price levels, each level a FIFO (insertion-ordered) map. That gives
 * O(log P) to find/insert a level, O(1) best price, and O(1) cancel by id, which a plain priority queue cannot
 * do (removing from the middle of a heap is O(n)). Cancels are the majority of real exchange traffic, so they
 * must be cheap.
 *
 * Every public mutator returns the events it produced, in order; the book itself keeps no event history.
 */
public final class OrderBook {

    private static final class Resting {
        final long id;
        final Side side;
        long price;
        long remaining;
        long arrival;   // sequence at which it joined the queue; informational, FIFO order is the level's map order
        Resting(long id, Side side, long price, long remaining, long arrival) {
            this.id = id; this.side = side; this.price = price; this.remaining = remaining; this.arrival = arrival;
        }
    }

    private static final class PriceLevel {
        final LinkedHashMap<Long, Resting> queue = new LinkedHashMap<>();
        long total;
        int count() { return queue.size(); }
    }

    private record LevelKey(Side side, long price) {}

    private final String symbol;
    private final TreeMap<Long, PriceLevel> bids = new TreeMap<>(Comparator.reverseOrder()); // firstKey = best bid
    private final TreeMap<Long, PriceLevel> asks = new TreeMap<>();                           // firstKey = best ask
    private final Map<Long, Resting> index = new HashMap<>();
    private final Set<Long> usedIds = new HashSet<>();
    private long seq;
    private long tradeSeq;

    public OrderBook(String symbol) { this.symbol = symbol; }

    public String symbol() { return symbol; }

    // ---------------------------------------------------------------- commands

    public List<Event> submit(Order o) {
        var out = new Out();
        if (o.quantity() <= 0) return out.reject(o.id(), o.quantity(), "quantity must be positive");
        if (o.type() == Type.LIMIT && o.price() <= 0) return out.reject(o.id(), o.quantity(), "limit price must be positive");
        if (o.type() == Type.MARKET && o.tif() == TimeInForce.GTC) return out.reject(o.id(), o.quantity(), "market order cannot be GTC");
        if (!usedIds.add(o.id())) return out.reject(o.id(), o.quantity(), "duplicate order id");
        // A market order with nothing to trade against is rejected rather than parked: resting a price-less
        // order would let it execute later at an arbitrary, possibly terrible, price.
        if (o.type() == Type.MARKET && opposite(o.side()).isEmpty()) return out.reject(o.id(), o.quantity(), "no liquidity");

        out.add(new Accepted(++seq, o.id()));
        execute(out, o.id(), o.side(), o.type(), o.tif(), o.price(), o.quantity());
        return out.finish();
    }

    public List<Event> cancel(long orderId) {
        var out = new Out();
        Resting r = index.get(orderId);
        if (r == null) return out.reject(orderId, 0, "unknown order");
        long qty = r.remaining;
        unlink(r, out);
        out.add(new Cancelled(++seq, orderId, qty, "user cancel"));
        return out.finish();
    }

    /**
     * Amend a RESTING order to a new price and a new remaining quantity.
     * Reducing size at the same price keeps queue position (the order only gives liquidity up). Changing price or
     * increasing size sends the order to the back of the queue: otherwise a trader could join the queue with a
     * tiny order and later inflate it, jumping everyone behind whom they should wait.
     */
    public List<Event> amend(long orderId, long newPrice, long newQty) {
        var out = new Out();
        Resting r = index.get(orderId);
        if (r == null) return out.reject(orderId, newQty, "unknown order");
        if (newQty <= 0 || newPrice <= 0) return out.reject(orderId, newQty, "invalid amend");

        if (newPrice == r.price && newQty <= r.remaining) {
            PriceLevel lvl = level(r.side, r.price);
            lvl.total -= r.remaining - newQty;
            r.remaining = newQty;
            out.touch(r.side, r.price);
            out.add(new Amended(++seq, orderId, newPrice, newQty, false));
            return out.finish();
        }
        Side side = r.side;
        unlink(r, out);
        out.add(new Amended(++seq, orderId, newPrice, newQty, true));
        // Re-enter as a fresh GTC limit: the new price may now cross the book and execute immediately.
        execute(out, orderId, side, Type.LIMIT, TimeInForce.GTC, newPrice, newQty);
        return out.finish();
    }

    // ---------------------------------------------------------------- matching core

    private void execute(Out out, long id, Side side, Type type, TimeInForce tif, long limit, long qty) {
        TreeMap<Long, PriceLevel> opp = opposite(side);

        if (tif == TimeInForce.FOK && availableAtOrBetter(side, type, limit, qty) < qty) {
            // Decided BEFORE touching the book: a partial fill that we then "undo" would have emitted trades.
            out.add(new Cancelled(++seq, id, qty, "FOK not fully fillable"));
            return;
        }

        long remaining = qty;
        while (remaining > 0 && !opp.isEmpty()) {
            var best = opp.firstEntry();
            long levelPrice = best.getKey();
            if (type == Type.LIMIT && !crosses(side, limit, levelPrice)) break;
            PriceLevel lvl = best.getValue();
            var it = lvl.queue.values().iterator();
            while (remaining > 0 && it.hasNext()) {
                Resting maker = it.next();            // head of the queue = earliest arrival = time priority
                long fill = Math.min(remaining, maker.remaining);
                remaining -= fill;
                maker.remaining -= fill;
                lvl.total -= fill;
                // Price improvement goes to the aggressor: the trade prints at the maker's price.
                out.add(new TradeEvent(++seq, ++tradeSeq, id, maker.id, side, levelPrice, fill));
                out.touch(maker.side, levelPrice);
                if (maker.remaining == 0) {
                    it.remove();
                    index.remove(maker.id);
                }
            }
            if (lvl.queue.isEmpty()) opp.remove(levelPrice);
        }

        if (remaining == 0) return;
        if (type == Type.LIMIT && tif == TimeInForce.GTC) {
            var r = new Resting(id, side, limit, remaining, seq);
            addToLevel(r);
            out.touch(side, limit);
        } else {
            out.add(new Cancelled(++seq, id, remaining, type == Type.MARKET ? "market remainder" : "IOC remainder"));
        }
    }

    private static boolean crosses(Side takerSide, long limit, long levelPrice) {
        return takerSide == Side.BUY ? levelPrice <= limit : levelPrice >= limit;
    }

    private long availableAtOrBetter(Side side, Type type, long limit, long needed) {
        long sum = 0;
        for (var e : opposite(side).entrySet()) {
            if (type == Type.LIMIT && !crosses(side, limit, e.getKey())) break;
            sum += e.getValue().total;
            if (sum >= needed) break;
        }
        return sum;
    }

    // ---------------------------------------------------------------- book maintenance

    private TreeMap<Long, PriceLevel> opposite(Side side) { return side == Side.BUY ? asks : bids; }
    private TreeMap<Long, PriceLevel> sideMap(Side side) { return side == Side.BUY ? bids : asks; }
    private PriceLevel level(Side side, long price) { return sideMap(side).get(price); }

    private void addToLevel(Resting r) {
        PriceLevel lvl = sideMap(r.side).computeIfAbsent(r.price, p -> new PriceLevel());
        lvl.queue.put(r.id, r);
        lvl.total += r.remaining;
        index.put(r.id, r);
    }

    private void unlink(Resting r, Out out) {
        PriceLevel lvl = level(r.side, r.price);
        lvl.queue.remove(r.id);
        lvl.total -= r.remaining;
        if (lvl.queue.isEmpty()) sideMap(r.side).remove(r.price);
        index.remove(r.id);
        out.touch(r.side, r.price);
    }

    /** Collects events and the set of price levels changed during ONE command, then emits one delta per level. */
    private final class Out {
        private final List<Event> events = new ArrayList<>();
        private final Map<LevelKey, Boolean> touched = new LinkedHashMap<>();

        void add(Event e) { events.add(e); }
        void touch(Side s, long price) { touched.put(new LevelKey(s, price), Boolean.TRUE); }

        List<Event> reject(long id, long qty, String reason) {
            events.add(new Rejected(++seq, id, qty, reason));
            return events;
        }

        List<Event> finish() {
            for (LevelKey k : touched.keySet()) {
                PriceLevel lvl = level(k.side(), k.price());
                events.add(new BookDelta(++seq, k.side(), k.price(), lvl == null ? 0 : lvl.total));
            }
            return events;
        }
    }

    // ---------------------------------------------------------------- read side

    public OptionalLong bestBid() { return bids.isEmpty() ? OptionalLong.empty() : OptionalLong.of(bids.firstKey()); }
    public OptionalLong bestAsk() { return asks.isEmpty() ? OptionalLong.empty() : OptionalLong.of(asks.firstKey()); }

    public OptionalLong remaining(long orderId) {
        Resting r = index.get(orderId);
        return r == null ? OptionalLong.empty() : OptionalLong.of(r.remaining);
    }

    public int restingOrders() { return index.size(); }

    public long restingQuantity() {
        long sum = 0;
        for (Resting r : index.values()) sum += r.remaining;
        return sum;
    }

    public long lastSeq() { return seq; }

    public L2Snapshot snapshot(int depth) {
        return new L2Snapshot(seq, levels(bids, depth), levels(asks, depth));
    }

    private static List<Level> levels(TreeMap<Long, PriceLevel> side, int depth) {
        var out = new ArrayList<Level>();
        for (var e : side.entrySet()) {
            if (out.size() >= depth) break;
            out.add(new Level(e.getKey(), e.getValue().total, e.getValue().count()));
        }
        return out;
    }
}
