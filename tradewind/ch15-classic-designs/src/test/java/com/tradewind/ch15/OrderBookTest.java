package com.tradewind.ch15;

import com.tradewind.ch15.Event.*;
import com.tradewind.ch15.Order.TimeInForce;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.tradewind.ch15.Order.Side.BUY;
import static com.tradewind.ch15.Order.Side.SELL;
import static org.assertj.core.api.Assertions.assertThat;

class OrderBookTest {
    OrderBook book;

    @BeforeEach
    void setUp() { book = new OrderBook("BTC-EUR"); }

    static List<TradeEvent> trades(List<Event> events) {
        return events.stream().filter(TradeEvent.class::isInstance).map(TradeEvent.class::cast).toList();
    }

    @Test
    void nonCrossingLimitOrdersRestOnBothSides() {
        book.submit(Order.limit(1, BUY, 99, 10));
        var ev = book.submit(Order.limit(2, SELL, 101, 5));
        assertThat(trades(ev)).isEmpty();
        assertThat(book.bestBid()).hasValue(99);
        assertThat(book.bestAsk()).hasValue(101);
    }

    @Test
    void tradeExecutesAtTheRestingOrdersPriceNotTheAggressors() {
        book.submit(Order.limit(1, SELL, 100, 10));
        var ev = book.submit(Order.limit(2, BUY, 105, 10)); // willing to pay 105, gets 100
        assertThat(trades(ev)).singleElement().satisfies(t -> {
            assertThat(t.price()).isEqualTo(100);
            assertThat(t.takerId()).isEqualTo(2);
            assertThat(t.makerId()).isEqualTo(1);
        });
        assertThat(book.restingOrders()).isZero();
    }

    @Test
    void partialFillLeavesRemainderOfTheAggressorResting() {
        book.submit(Order.limit(1, SELL, 100, 4));
        book.submit(Order.limit(2, BUY, 100, 10));
        assertThat(book.remaining(2)).hasValue(6);
        assertThat(book.bestBid()).hasValue(100);
        assertThat(book.bestAsk()).isEmpty();
    }

    @Test
    void betterPriceIsFilledFirst() {
        book.submit(Order.limit(1, SELL, 102, 5));
        book.submit(Order.limit(2, SELL, 100, 5));
        var t = trades(book.submit(Order.market(3, BUY, 5)));
        assertThat(t).singleElement().satisfies(x -> assertThat(x.makerId()).isEqualTo(2));
    }

    @Test
    void samePriceIsFilledInArrivalOrder() {
        book.submit(Order.limit(1, SELL, 100, 5));
        book.submit(Order.limit(2, SELL, 100, 5));
        book.submit(Order.limit(3, SELL, 100, 5));
        var t = trades(book.submit(Order.market(4, BUY, 12)));
        assertThat(t).extracting(TradeEvent::makerId).containsExactly(1L, 2L, 3L);
        assertThat(t).extracting(TradeEvent::quantity).containsExactly(5L, 5L, 2L);
    }

    @Test
    void marketOrderSweepsMultipleLevelsAndPaysEachLevelsPrice() {
        book.submit(Order.limit(1, SELL, 100, 5));
        book.submit(Order.limit(2, SELL, 101, 5));
        var t = trades(book.submit(Order.market(3, BUY, 8)));
        assertThat(t).extracting(TradeEvent::price).containsExactly(100L, 101L);
        assertThat(book.remaining(2)).hasValue(2);
    }

    @Test
    void marketOrderAgainstEmptyBookIsRejectedAndNeverRests() {
        var ev = book.submit(Order.market(1, BUY, 10));
        assertThat(ev).singleElement().isInstanceOf(Rejected.class);
        assertThat(book.restingOrders()).isZero();
        assertThat(book.bestBid()).isEmpty();
    }

    @Test
    void marketOrderLargerThanLiquidityCancelsItsRemainder() {
        book.submit(Order.limit(1, SELL, 100, 5));
        var ev = book.submit(Order.market(2, BUY, 8));
        assertThat(ev).filteredOn(Cancelled.class::isInstance).singleElement()
                .satisfies(e -> assertThat(((Cancelled) e).quantity()).isEqualTo(3));
        assertThat(book.remaining(2)).isEmpty();
    }

    @Test
    void iocFillsWhatItCanAndCancelsTheRest() {
        book.submit(Order.limit(1, SELL, 100, 5));
        var ev = book.submit(Order.limit(2, BUY, 100, 8, TimeInForce.IOC));
        assertThat(trades(ev)).hasSize(1);
        assertThat(ev).anyMatch(e -> e instanceof Cancelled c && c.quantity() == 3);
        assertThat(book.bestBid()).isEmpty(); // nothing rests
    }

    @Test
    void fokThatCannotFullyFillLeavesTheBookUntouched() {
        book.submit(Order.limit(1, SELL, 100, 5));
        var before = book.snapshot(10);
        var ev = book.submit(Order.limit(2, BUY, 100, 8, TimeInForce.FOK));
        assertThat(trades(ev)).isEmpty();
        assertThat(ev).anyMatch(e -> e instanceof Cancelled c && c.quantity() == 8);
        assertThat(book.snapshot(10).asks()).isEqualTo(before.asks());
    }

    @Test
    void fokThatCanFullyFillExecutesAcrossLevels() {
        book.submit(Order.limit(1, SELL, 100, 5));
        book.submit(Order.limit(2, SELL, 101, 5));
        var ev = book.submit(Order.limit(3, BUY, 101, 8, TimeInForce.FOK));
        assertThat(trades(ev)).extracting(TradeEvent::quantity).containsExactly(5L, 3L);
    }

    @Test
    void fokRespectsItsLimitPrice() {
        book.submit(Order.limit(1, SELL, 100, 5));
        book.submit(Order.limit(2, SELL, 105, 5));
        var ev = book.submit(Order.limit(3, BUY, 101, 8, TimeInForce.FOK)); // only 5 is available at <= 101
        assertThat(trades(ev)).isEmpty();
    }

    @Test
    void cancelRemovesTheOrderAndUnknownCancelIsRejected() {
        book.submit(Order.limit(1, BUY, 99, 10));
        assertThat(book.cancel(1)).anyMatch(e -> e instanceof Cancelled c && c.quantity() == 10);
        assertThat(book.bestBid()).isEmpty();
        assertThat(book.cancel(1)).singleElement().isInstanceOf(Rejected.class);
    }

    @Test
    void reducingSizeKeepsQueuePosition() {
        book.submit(Order.limit(1, SELL, 100, 10));
        book.submit(Order.limit(2, SELL, 100, 10));
        var amend = book.amend(1, 100, 4);
        assertThat(amend).anyMatch(e -> e instanceof Amended a && !a.lostPriority());
        var t = trades(book.submit(Order.market(3, BUY, 4)));
        assertThat(t).singleElement().satisfies(x -> assertThat(x.makerId()).isEqualTo(1)); // still first
    }

    @Test
    void increasingSizeLosesQueuePosition() {
        book.submit(Order.limit(1, SELL, 100, 10));
        book.submit(Order.limit(2, SELL, 100, 10));
        var amend = book.amend(1, 100, 15);
        assertThat(amend).anyMatch(e -> e instanceof Amended a && a.lostPriority());
        var t = trades(book.submit(Order.market(3, BUY, 4)));
        assertThat(t).singleElement().satisfies(x -> assertThat(x.makerId()).isEqualTo(2)); // went to the back
    }

    @Test
    void amendingPriceAcrossTheBookExecutesImmediately() {
        book.submit(Order.limit(1, SELL, 100, 5));
        book.submit(Order.limit(2, BUY, 95, 5));
        var ev = book.amend(2, 100, 5);
        assertThat(trades(ev)).singleElement().satisfies(t -> assertThat(t.price()).isEqualTo(100));
        assertThat(book.restingOrders()).isZero();
    }

    @Test
    void invalidAndDuplicateOrdersAreRejectedWithoutEffect() {
        assertThat(book.submit(Order.limit(1, BUY, 100, 0))).singleElement().isInstanceOf(Rejected.class);
        assertThat(book.submit(Order.limit(2, BUY, 0, 5))).singleElement().isInstanceOf(Rejected.class);
        book.submit(Order.limit(3, BUY, 100, 5));
        assertThat(book.submit(Order.limit(3, BUY, 100, 5))).singleElement().isInstanceOf(Rejected.class);
        assertThat(book.restingQuantity()).isEqualTo(5);
    }

    @Test
    void sequenceNumbersAreGaplessAndIncreasing() {
        long expected = 1;
        var all = new java.util.ArrayList<Event>();
        all.addAll(book.submit(Order.limit(1, SELL, 100, 5)));
        all.addAll(book.submit(Order.limit(2, BUY, 100, 3)));
        all.addAll(book.cancel(1));
        all.addAll(book.cancel(99));
        for (Event e : all) assertThat(e.seq()).isEqualTo(expected++);
        assertThat(book.lastSeq()).isEqualTo(expected - 1);
    }

    @Test
    void l2SnapshotAggregatesOrdersPerPriceLevelBestFirst() {
        book.submit(Order.limit(1, BUY, 99, 5));
        book.submit(Order.limit(2, BUY, 99, 7));
        book.submit(Order.limit(3, BUY, 98, 4));
        book.submit(Order.limit(4, SELL, 101, 3));
        book.submit(Order.limit(5, SELL, 102, 9));
        var s = book.snapshot(10);
        assertThat(s.bids()).containsExactly(new L2Snapshot.Level(99, 12, 2), new L2Snapshot.Level(98, 4, 1));
        assertThat(s.asks()).containsExactly(new L2Snapshot.Level(101, 3, 1), new L2Snapshot.Level(102, 9, 1));
        assertThat(book.snapshot(1).bids()).hasSize(1);
        assertThat(s.seq()).isEqualTo(book.lastSeq());
    }

    @Test
    void deltasCarryAbsoluteLevelTotalsAndZeroForRemovedLevels() {
        book.submit(Order.limit(1, SELL, 100, 5));
        var ev = book.submit(Order.limit(2, BUY, 100, 5));
        assertThat(ev).filteredOn(BookDelta.class::isInstance).singleElement()
                .isEqualTo(new BookDelta(ev.get(ev.size() - 1).seq(), SELL, 100, 0));
    }
}
