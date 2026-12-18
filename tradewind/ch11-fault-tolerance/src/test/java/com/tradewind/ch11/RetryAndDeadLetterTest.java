package com.tradewind.ch11;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class RetryAndDeadLetterTest {

    @Test
    void retryBudgetCapsRetriesDuringATotalOutage() {
        var budget = new RetryBudget(0.1, 10);
        var attempts = new AtomicInteger();

        for (int i = 0; i < 100; i++) {
            assertThatThrownBy(() -> budget.execute(() -> {
                attempts.incrementAndGet();
                throw new IllegalStateException("dependency down");
            }, 3)).isInstanceOf(IllegalStateException.class);
        }

        // naive "3 attempts each" would be 300 calls; the budget holds it near 100 requests + 10% retries
        assertThat(budget.retries()).isBetween(9L, 10L);
        assertThat(attempts.get()).isEqualTo(100 + (int) budget.retries());
    }

    @Test
    void aTransientFailureIsRetriedWhenBudgetAllows() {
        var budget = new RetryBudget(0.5, 5);
        budget.recordRequest(); // pre-earn tokens: 0.5
        budget.recordRequest(); // 1.0 -> one retry available
        var calls = new AtomicInteger();

        String result = budget.execute(() -> {
            if (calls.incrementAndGet() == 1) throw new IllegalStateException("blip");
            return "ok";
        }, 3);

        assertThat(result).isEqualTo("ok");
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    void budgetRefillsWhenTrafficSucceeds() {
        var budget = new RetryBudget(0.1, 10);
        assertThat(budget.tryAcquireRetry()).isFalse();

        for (int i = 0; i < 10; i++) budget.execute(() -> "ok", 3);

        assertThat(budget.tryAcquireRetry()).isTrue();
    }

    @Test
    void invalidRatioIsRejected() {
        assertThatThrownBy(() -> new RetryBudget(1.5, 1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aPoisonMessageIsParkedAndTheQueueKeepsMoving() {
        var processed = new ArrayList<String>();
        var handler = new DeadLetterHandler(m -> {
            if (m.equals("poison")) throw new IllegalArgumentException("cannot parse");
            processed.add(m);
        }, 3);

        for (var m : List.of("a", "poison", "b")) handler.process(m);

        assertThat(processed).containsExactly("a", "b");
        assertThat(handler.deadLetters()).hasSize(1);
        var dl = handler.deadLetters().get(0);
        assertThat(dl.message()).isEqualTo("poison");
        assertThat(dl.attempts()).isEqualTo(3);
        assertThat(dl.reason()).contains("IllegalArgumentException").contains("cannot parse");
    }

    @Test
    void aMessageThatSucceedsOnALaterAttemptIsNotDeadLettered() {
        var calls = new AtomicInteger();
        var handler = new DeadLetterHandler(m -> {
            if (calls.incrementAndGet() < 3) throw new IllegalStateException("flaky");
        }, 3);

        assertThat(handler.process("m")).isTrue();
        assertThat(handler.deadLetters()).isEmpty();
    }

    @Test
    void redriveReprocessesDeadLettersAfterTheFix() {
        var bugFixed = new java.util.concurrent.atomic.AtomicBoolean(false);
        var handler = new DeadLetterHandler(m -> {
            if (!bugFixed.get()) throw new IllegalStateException("bug");
        }, 2);
        handler.process("x");
        handler.process("y");
        assertThat(handler.deadLetters()).hasSize(2);

        bugFixed.set(true);

        assertThat(handler.redrive()).isEqualTo(2);
        assertThat(handler.deadLetters()).isEmpty();
    }
}
