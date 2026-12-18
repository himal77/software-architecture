package com.tradewind.ch15;

import com.tradewind.ch15.Event.*;
import com.tradewind.ch15.MatchingEngine.Command;
import com.tradewind.ch15.Order.Side;
import com.tradewind.ch15.Order.TimeInForce;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Randomised property tests. The seed is fixed, so a failure is reproducible: the "random" input is the same
 * on every machine and every run, yet it covers thousands of interleavings no hand-written case would.
 */
class EngineInvariantsTest {
    static final int OPS = 20_000;

    /** Generates a command stream around a mid price of 1000; ids are unique and increasing. */
    static List<Command> generate(long seed, int n, boolean withAmends) {
        var rnd = new Random(seed);
        var cmds = new ArrayList<Command>();
        long nextId = 1;
        for (int i = 0; i < n; i++) {
            int roll = rnd.nextInt(100);
            Side side = rnd.nextBoolean() ? Side.BUY : Side.SELL;
            long qty = 1 + rnd.nextInt(20);
            long price = 990 + rnd.nextInt(21);
            if (roll < 62) cmds.add(new Command.New(Order.limit(nextId++, side, price, qty)));
            else if (roll < 70) cmds.add(new Command.New(Order.market(nextId++, side, qty)));
            else if (roll < 76) cmds.add(new Command.New(Order.limit(nextId++, side, price, qty, TimeInForce.IOC)));
            else if (roll < 82) cmds.add(new Command.New(Order.limit(nextId++, side, price, qty, TimeInForce.FOK)));
            else if (roll < 94 || !withAmends) cmds.add(new Command.Cancel(1 + rnd.nextInt((int) Math.max(1, nextId))));
            else cmds.add(new Command.Amend(1 + rnd.nextInt((int) Math.max(1, nextId)), price, qty));
        }
        return cmds;
    }

    @Test
    void bookIsNeverCrossedAfterAnyCommand() {
        var book = new OrderBook("X");
        for (Command c : generate(42, OPS, true)) {
            MatchingEngine.apply(book, c);
            if (book.bestBid().isPresent() && book.bestAsk().isPresent())
                assertThat(book.bestBid().getAsLong()).isLessThan(book.bestAsk().getAsLong());
        }
    }

    @Test
    void quantityIsConserved() {
        var book = new OrderBook("X");
        long submitted = 0, traded = 0, cancelledByEngine = 0, userCancelled = 0, rejected = 0;
        for (Command c : generate(7, OPS, false)) {
            var ev = MatchingEngine.apply(book, c);
            if (c instanceof Command.New n) submitted += n.order().quantity();
            for (Event e : ev) {
                if (e instanceof TradeEvent t) traded += t.quantity();
                if (e instanceof Cancelled x) { if (c instanceof Command.Cancel) userCancelled += x.quantity(); else cancelledByEngine += x.quantity(); }
                if (e instanceof Rejected r && c instanceof Command.New) rejected += r.quantity();
            }
        }
        // A traded unit leaves BOTH a taker and a maker order, hence the factor 2. Everything else submitted was
        // cancelled by the engine (IOC/FOK/market remainder), cancelled by the user, rejected, or is still resting.
        assertThat(submitted).isEqualTo(2 * traded + cancelledByEngine + userCancelled + rejected + book.restingQuantity());
    }

    @Test
    void noTradeExecutesWorseThanEitherSidesLimit() {
        var limits = new HashMap<Long, Long>(); // id -> limit price, absent for market orders
        var book = new OrderBook("X");
        long tradeCount = 0;
        for (Command c : generate(99, OPS, true)) {
            if (c instanceof Command.New n && n.order().type() == Order.Type.LIMIT) limits.put(n.order().id(), n.order().price());
            if (c instanceof Command.Amend a) limits.put(a.orderId(), a.price()); // an accepted amend changes the limit
            for (Event e : MatchingEngine.apply(book, c)) {
                if (!(e instanceof TradeEvent t)) continue;
                tradeCount++;
                long buyId = t.takerSide() == Side.BUY ? t.takerId() : t.makerId();
                long sellId = t.takerSide() == Side.BUY ? t.makerId() : t.takerId();
                Long buyLimit = limits.get(buyId), sellLimit = limits.get(sellId);
                if (buyLimit != null) assertThat(t.price()).isLessThanOrEqualTo(buyLimit);
                if (sellLimit != null) assertThat(t.price()).isGreaterThanOrEqualTo(sellLimit);
                // Stronger than "within both limits": the price must be exactly the resting order's limit.
                long makerId = t.makerId();
                assertThat(t.price()).isEqualTo(limits.get(makerId));
            }
        }
        assertThat(tradeCount).isGreaterThan(1_000); // the generator must actually exercise matching
    }

    @Test
    void makersAreAlwaysFilledInFifoOrderWithinAPriceLevel() {
        var book = new OrderBook("X");
        var queues = new HashMap<String, ArrayDeque<Long>>(); // "BUY@995" -> ids in arrival order
        long checked = 0;
        for (Command c : generate(2024, OPS, false)) { // no amends: those deliberately reorder
            long id = c instanceof Command.New n ? n.order().id() : -1;
            Side side = c instanceof Command.New n ? n.order().side() : null;
            long price = c instanceof Command.New n ? n.order().price() : 0;
            var events = MatchingEngine.apply(book, c);
            for (Event e : events) {
                if (e instanceof TradeEvent t) {
                    String key = t.takerSide().opposite() + "@" + t.price();
                    var q = queues.get(key);
                    assertThat(q).isNotNull();
                    assertThat(q.peekFirst()).as("maker must be the earliest resting order at %s", key).isEqualTo(t.makerId());
                    if (book.remaining(t.makerId()).isEmpty()) q.pollFirst();
                    checked++;
                } else if (e instanceof Cancelled x && c instanceof Command.Cancel) {
                    queues.values().forEach(q -> q.remove(x.orderId()));
                }
            }
            if (id >= 0 && book.remaining(id).isPresent()) // joined the queue after matching
                queues.computeIfAbsent(side + "@" + price, k -> new ArrayDeque<>()).addLast(id);
        }
        assertThat(checked).isGreaterThan(1_000);
    }

    @Test
    void replayingTheSameInputGivesByteIdenticalOutput() {
        var log = generate(5, OPS, true);
        String first = MatchingEngine.render(MatchingEngine.replay("X", log));
        String second = MatchingEngine.render(MatchingEngine.replay("X", generate(5, OPS, true))); // regenerated from the seed
        assertThat(first.getBytes(StandardCharsets.UTF_8)).isEqualTo(second.getBytes(StandardCharsets.UTF_8));
        assertThat(first).isNotEmpty();
    }

    @Test
    void applyingDeltasToAnEmptyL2ReproducesTheBookSnapshot() {
        // This is what a market data client does: start from nothing, apply the delta stream, end up with the book.
        var book = new OrderBook("X");
        var bids = new TreeMap<Long, Long>();
        var asks = new TreeMap<Long, Long>();
        for (Command c : generate(11, OPS, true)) {
            for (Event e : MatchingEngine.apply(book, c)) {
                if (e instanceof BookDelta d) {
                    var m = d.side() == Side.BUY ? bids : asks;
                    if (d.totalQuantity() == 0) m.remove(d.price()); else m.put(d.price(), d.totalQuantity());
                }
            }
        }
        var snap = book.snapshot(Integer.MAX_VALUE);
        var snapBids = new TreeMap<Long, Long>();
        var snapAsks = new TreeMap<Long, Long>();
        snap.bids().forEach(l -> snapBids.put(l.price(), l.quantity()));
        snap.asks().forEach(l -> snapAsks.put(l.price(), l.quantity()));
        assertThat(bids).isEqualTo(snapBids);
        assertThat(asks).isEqualTo(snapAsks);
    }

    @Test
    void sequenceNumbersStayGaplessOverTheWholeRun() {
        var book = new OrderBook("X");
        long expected = 1;
        for (Command c : generate(3, 5_000, true))
            for (Event e : MatchingEngine.apply(book, c)) assertThat(e.seq()).isEqualTo(expected++);
    }

    @Test
    void throughputFloorIsVeryConservative() {
        // 100k orders in under 5 s is ~20k orders/s; a real engine does millions/s. The floor only catches an
        // accidental O(n^2) (for example a linear scan per cancel) and cannot flake on a loaded CI machine.
        var cmds = generate(1, 100_000, false);
        var book = new OrderBook("X");
        long start = System.nanoTime();
        for (Command c : cmds) MatchingEngine.apply(book, c);
        long millis = (System.nanoTime() - start) / 1_000_000;
        assertThat(millis).as("elapsed ms").isLessThan(5_000);
    }
}
