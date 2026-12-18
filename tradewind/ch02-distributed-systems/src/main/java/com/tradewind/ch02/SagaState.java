package com.tradewind.ch02;

import java.util.ArrayList;
import java.util.List;

/**
 * The persisted record of a saga: this, not the orchestrator's memory, is the source of truth, which is what
 * lets a restarted process resume. Immutable so a store can hand it out without defensive copying surprises.
 */
public record SagaState(String sagaId, Status status, List<String> completedSteps, String failedStep) {

    public enum Status { RUNNING, COMPENSATING, COMPLETED, COMPENSATED }

    public SagaState {
        completedSteps = List.copyOf(completedSteps);
    }

    public static SagaState started(String sagaId) {
        return new SagaState(sagaId, Status.RUNNING, List.of(), null);
    }

    public SagaState withCompleted(String step) {
        List<String> next = new ArrayList<>(completedSteps);
        next.add(step);
        return new SagaState(sagaId, status, next, failedStep);
    }

    public SagaState withoutLastCompleted() {
        List<String> next = new ArrayList<>(completedSteps);
        next.remove(next.size() - 1);
        return new SagaState(sagaId, status, next, failedStep);
    }

    public SagaState withStatus(Status s) {
        return new SagaState(sagaId, s, completedSteps, failedStep);
    }

    public SagaState compensatingBecauseOf(String step) {
        return new SagaState(sagaId, Status.COMPENSATING, completedSteps, step);
    }
}
