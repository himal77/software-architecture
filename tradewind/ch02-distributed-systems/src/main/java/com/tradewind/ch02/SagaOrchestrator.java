package com.tradewind.ch02;

import com.tradewind.ch02.SagaState.Status;

import java.util.List;

/**
 * Orchestration-style saga: one component owns the order of steps and persists progress after every step.
 *
 * Forward: run steps in order, saving after each. On a step failure: switch to COMPENSATING and undo exactly
 * the steps that completed, in reverse. The failed step itself is not compensated (it did not complete; it is
 * the step's own job to be atomic).
 *
 * run() is also resume(): call it again with the same sagaId after a crash and it continues from the
 * persisted state. A crash is modelled by an Error/escaping exception, which this class deliberately does not
 * catch: only RuntimeException means "the step said no", anything else means "we died mid-flight".
 *
 * Compensation failures are NOT swallowed: the saga stays COMPENSATING and the next run() retries the same
 * compensation. In real systems compensations are retried forever with alerting; abandoning one leaves
 * money reserved with no owner.
 */
public class SagaOrchestrator {

    private final List<SagaStep> steps;
    private final SagaStateStore store;

    public SagaOrchestrator(List<SagaStep> steps, SagaStateStore store) {
        this.steps = List.copyOf(steps);
        this.store = store;
    }

    public SagaState run(String sagaId) {
        SagaState state = store.load(sagaId).orElseGet(() -> {
            SagaState fresh = SagaState.started(sagaId);
            store.save(fresh);
            return fresh;
        });

        if (state.status() == Status.RUNNING) {
            state = forward(state);
        }
        if (state.status() == Status.COMPENSATING) {
            state = compensate(state);
        }
        return state;
    }

    private SagaState forward(SagaState state) {
        // completedSteps is always a prefix of steps, so resume = skip that prefix.
        for (int i = state.completedSteps().size(); i < steps.size(); i++) {
            SagaStep step = steps.get(i);
            try {
                step.execute(state.sagaId());
            } catch (RuntimeException e) {
                state = state.compensatingBecauseOf(step.name());
                store.save(state);
                return state;
            }
            state = state.withCompleted(step.name());
            store.save(state);
        }
        state = state.withStatus(Status.COMPLETED);
        store.save(state);
        return state;
    }

    private SagaState compensate(SagaState state) {
        while (!state.completedSteps().isEmpty()) {
            int last = state.completedSteps().size() - 1;
            steps.get(last).compensate(state.sagaId());      // may throw: state stays COMPENSATING
            state = state.withoutLastCompleted();
            store.save(state);                                // persisted per step so we never undo twice needlessly
        }
        state = state.withStatus(Status.COMPENSATED);
        store.save(state);
        return state;
    }
}
