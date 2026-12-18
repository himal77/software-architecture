package com.tradewind.ch15;

import com.tradewind.ch15.Event.TradeEvent;
import com.tradewind.ch15.MatchingEngine.Command;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;

import static com.tradewind.ch15.Order.Side.BUY;
import static com.tradewind.ch15.Order.Side.SELL;
import static org.assertj.core.api.Assertions.assertThat;

class MatchingEngineThreadTest {

    @Test
    void threadedEngineProcessesQueueInOrder() throws Exception {
        var engine = new MatchingEngine("BTC-EUR", 16);
        engine.start();
        engine.enqueue(new Command.New(Order.limit(1, SELL, 100, 5)));
        engine.enqueue(new Command.New(Order.limit(2, BUY, 100, 5)));
        engine.shutdown();
        assertThat(engine.output()).anyMatch(e -> e instanceof TradeEvent t && t.makerId() == 1 && t.takerId() == 2);
        assertThat(engine.book().restingOrders()).isZero();
    }

    @Test
    void concurrentProducersStillYieldAReplayableDeterministicLog() throws Exception {
        // Which producer wins a race is nondeterministic, and that is fine: the queue fixes ONE total order, the
        // engine records it, and replaying that recorded log must reproduce the output exactly. This is how a
        // hot standby or an auditor reconstructs the live run.
        var engine = new MatchingEngine("BTC-EUR", 64);
        engine.start();
        int producers = 4, perProducer = 2_000;
        var start = new CountDownLatch(1);
        var threads = new ArrayList<Thread>();
        for (int p = 0; p < producers; p++) {
            final int base = p * perProducer;
            var t = new Thread(() -> {
                try {
                    start.await();
                    for (int i = 0; i < perProducer; i++) {
                        long id = base + i + 1;
                        var side = (id % 2 == 0) ? BUY : SELL;
                        engine.enqueue(new Command.New(Order.limit(id, side, 995 + (id % 11), 1 + (id % 7))));
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            threads.add(t);
            t.start();
        }
        start.countDown();
        for (var t : threads) t.join();
        engine.shutdown();

        List<Command> recorded = engine.inputLog();
        assertThat(recorded).hasSize(producers * perProducer);
        assertThat(MatchingEngine.render(MatchingEngine.replay("BTC-EUR", recorded)))
                .isEqualTo(MatchingEngine.render(engine.output()));
        assertThat(engine.output()).isNotEmpty();
    }

    @Test
    void replayedBookEqualsLiveBook() throws Exception {
        var engine = new MatchingEngine("ETH-EUR", 8);
        engine.start();
        for (int i = 1; i <= 50; i++)
            engine.enqueue(new Command.New(Order.limit(i, i % 2 == 0 ? BUY : SELL, 100 + (i % 5) - 2, 3)));
        engine.enqueue(new Command.Cancel(7));
        engine.shutdown();
        var replayed = MatchingEngine.replayBook("ETH-EUR", engine.inputLog());
        assertThat(replayed.snapshot(100)).isEqualTo(engine.book().snapshot(100));
    }
}
