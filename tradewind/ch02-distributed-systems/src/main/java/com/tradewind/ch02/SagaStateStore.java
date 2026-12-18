package com.tradewind.ch02;

import java.util.Optional;

/** Durable saga log. In production: a Postgres table (or Temporal's history). Here: a map that outlives the orchestrator. */
public interface SagaStateStore {
    Optional<SagaState> load(String sagaId);

    void save(SagaState state);
}
