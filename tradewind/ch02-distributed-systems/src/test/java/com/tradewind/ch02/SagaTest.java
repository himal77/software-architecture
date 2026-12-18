package com.tradewind.ch02;

import com.tradewind.ch02.SagaState.Status;
import com.tradewind.ch02.TradeSaga.Exchange;
import com.tradewind.ch02.TradeSaga.Wallet;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SagaTest {

    /** Simulates the orchestrator process dying: an Error is not a "step said no", so it is not caught. */
    static class ProcessCrash extends Error { }

    private final Wallet wallet = new Wallet(Money.of("100000", "EUR"));
    private final Exchange exchange = new Exchange();
    private final Order order = new Order(UUID.randomUUID(), "acc-1", "BTC", Order.Side.BUY, 1,
            Money.of("60000", "EUR"), Instant.parse("2026-01-01T00:00:00Z"));

    private SagaOrchestrator orchestrator(SagaStateStore store) {
        return new SagaOrchestrator(TradeSaga.steps(wallet, exchange, order), store);
    }

    /** Wraps steps so every execute/compensate call is logged, to assert exact order. */
    private static List<SagaStep> logging(List<SagaStep> steps, List<String> log) {
        return steps.stream().map(s -> SagaStep.of(s.name(),
                id -> { log.add("do:" + s.name()); s.execute(id); },
                id -> { log.add("undo:" + s.name()); s.compensate(id); })).toList();
    }

    @Test
    void happyPathCompletesAllSteps() {
        SagaState result = orchestrator(new InMemorySagaStateStore()).run("saga-1");

        assertThat(result.status()).isEqualTo(Status.COMPLETED);
        assertThat(result.completedSteps()).containsExactly("reserve-funds", "place-order", "settle");
        assertThat(wallet.balance()).isEqualTo(Money.of("40000", "EUR"));
    }

    @Test
    void failureInTheLastStepCompensatesCompletedStepsInReverse() {
        wallet.failSettle = true;
        List<String> log = new ArrayList<>();
        var saga = new SagaOrchestrator(logging(TradeSaga.steps(wallet, exchange, order), log), new InMemorySagaStateStore());

        SagaState result = saga.run("saga-1");

        assertThat(result.status()).isEqualTo(Status.COMPENSATED);
        assertThat(result.failedStep()).isEqualTo("settle");
        // The failed step is never compensated; completed ones are undone newest first.
        assertThat(log).containsExactly("do:reserve-funds", "do:place-order", "do:settle",
                "undo:place-order", "undo:reserve-funds");
        assertThat(exchange.hasOpenOrder("saga-1")).isFalse();
        assertThat(wallet.reservationCount()).isZero();
        assertThat(wallet.balance()).isEqualTo(Money.of("100000", "EUR"));
    }

    @Test
    void failureInTheMiddleCompensatesOnlyWhatCompleted() {
        exchange.rejectOrders = true;
        List<String> log = new ArrayList<>();
        var saga = new SagaOrchestrator(logging(TradeSaga.steps(wallet, exchange, order), log), new InMemorySagaStateStore());

        SagaState result = saga.run("saga-1");

        assertThat(result.status()).isEqualTo(Status.COMPENSATED);
        assertThat(log).containsExactly("do:reserve-funds", "do:place-order", "undo:reserve-funds");
        assertThat(wallet.available()).isEqualTo(Money.of("100000", "EUR"));
    }

    @Test
    void failureInTheFirstStepNeedsNoCompensation() {
        Wallet poor = new Wallet(Money.of("10", "EUR"));
        List<String> log = new ArrayList<>();
        var saga = new SagaOrchestrator(logging(TradeSaga.steps(poor, exchange, order), log), new InMemorySagaStateStore());

        SagaState result = saga.run("saga-1");

        assertThat(result.status()).isEqualTo(Status.COMPENSATED);
        assertThat(log).containsExactly("do:reserve-funds");
    }

    @Test
    void crashedOrchestratorResumesFromPersistedStateWithoutRepeatingFinishedSteps() {
        InMemorySagaStateStore store = new InMemorySagaStateStore();   // survives the "crash"
        List<String> log = new ArrayList<>();

        // Process 1 dies while placing the order (reserve-funds already recorded).
        List<SagaStep> dying = new ArrayList<>(logging(TradeSaga.steps(wallet, exchange, order), log));
        dying.set(1, SagaStep.of("place-order", id -> { throw new ProcessCrash(); }, exchange::cancel));
        assertThatThrownBy(() -> new SagaOrchestrator(dying, store).run("saga-1")).isInstanceOf(ProcessCrash.class);
        assertThat(store.load("saga-1").orElseThrow().completedSteps()).containsExactly("reserve-funds");

        // Process 2 starts, with a healthy exchange, and resumes the same saga id.
        log.clear();
        SagaState result = new SagaOrchestrator(logging(TradeSaga.steps(wallet, exchange, order), log), store).run("saga-1");

        assertThat(result.status()).isEqualTo(Status.COMPLETED);
        assertThat(log).containsExactly("do:place-order", "do:settle");   // reserve-funds NOT repeated
        assertThat(wallet.balance()).isEqualTo(Money.of("40000", "EUR"));
    }

    @Test
    void stepsRerunAfterACrashBetweenEffectAndRecordingAreIdempotent() {
        InMemorySagaStateStore store = new InMemorySagaStateStore();
        // Crash AFTER the wallet reserved but BEFORE the orchestrator could save "reserve-funds done".
        List<SagaStep> dying = new ArrayList<>(TradeSaga.steps(wallet, exchange, order));
        SagaStep real = dying.get(0);
        dying.set(0, SagaStep.of("reserve-funds", id -> { real.execute(id); throw new ProcessCrash(); }, real::compensate));
        assertThatThrownBy(() -> new SagaOrchestrator(dying, store).run("saga-1")).isInstanceOf(ProcessCrash.class);

        SagaState result = orchestrator(store).run("saga-1");          // reserve runs a second time

        assertThat(result.status()).isEqualTo(Status.COMPLETED);
        assertThat(wallet.balance()).isEqualTo(Money.of("40000", "EUR"));   // reserved once, not twice
    }

    @Test
    void failingCompensationKeepsTheSagaCompensatingAndIsRetriedOnNextRun() {
        wallet.failSettle = true;
        InMemorySagaStateStore store = new InMemorySagaStateStore();
        int[] cancelAttempts = {0};
        List<SagaStep> steps = new ArrayList<>(TradeSaga.steps(wallet, exchange, order));
        steps.set(1, SagaStep.of("place-order", exchange::place, id -> {
            if (cancelAttempts[0]++ == 0) throw new IllegalStateException("exchange unreachable");
            exchange.cancel(id);
        }));
        var saga = new SagaOrchestrator(steps, store);

        assertThatThrownBy(() -> saga.run("saga-1")).isInstanceOf(IllegalStateException.class);
        assertThat(store.load("saga-1").orElseThrow().status()).isEqualTo(Status.COMPENSATING);
        assertThat(wallet.reservationCount()).isEqualTo(1);             // funds still held: must not be forgotten

        SagaState result = saga.run("saga-1");

        assertThat(result.status()).isEqualTo(Status.COMPENSATED);
        assertThat(wallet.reservationCount()).isZero();
    }

    @Test
    void finishedSagaIsNotRunAgain() {
        InMemorySagaStateStore store = new InMemorySagaStateStore();
        orchestrator(store).run("saga-1");

        SagaState again = orchestrator(store).run("saga-1");

        assertThat(again.status()).isEqualTo(Status.COMPLETED);
        assertThat(wallet.balance()).isEqualTo(Money.of("40000", "EUR"));
    }
}
