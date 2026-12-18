package com.tradewind.ch02;

/**
 * One local transaction plus the action that semantically undoes it.
 * BOTH methods must be idempotent: the orchestrator can crash after a step ran but before it recorded the fact,
 * so on resume the step may run again. The sagaId doubles as the idempotency key passed to the downstream service.
 */
public interface SagaStep {
    String name();

    void execute(String sagaId);

    void compensate(String sagaId);

    static SagaStep of(String name, java.util.function.Consumer<String> execute, java.util.function.Consumer<String> compensate) {
        return new SagaStep() {
            public String name() { return name; }
            public void execute(String sagaId) { execute.accept(sagaId); }
            public void compensate(String sagaId) { compensate.accept(sagaId); }
        };
    }
}
