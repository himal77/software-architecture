package com.tradewind.ch02;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public class InMemorySagaStateStore implements SagaStateStore {
    private final ConcurrentHashMap<String, SagaState> states = new ConcurrentHashMap<>();

    @Override
    public Optional<SagaState> load(String sagaId) {
        return Optional.ofNullable(states.get(sagaId));
    }

    @Override
    public void save(SagaState state) {
        states.put(state.sagaId(), state);
    }
}
