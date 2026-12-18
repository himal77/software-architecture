package com.tradewind.ch10;

import java.util.HashMap;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * Migrates old event shapes to the current one while READING. The store is never rewritten: history is
 * immutable, and a rewrite of millions of events is a risky migration we avoid by chaining small steps
 * (v1 -> v2 -> v3 ...) instead of one function per old version.
 */
public final class EventUpcaster {

    private record Key(String type, int fromVersion) {}

    private final Map<Key, UnaryOperator<Map<String, String>>> steps = new HashMap<>();

    public EventUpcaster register(String type, int fromVersion, UnaryOperator<Map<String, String>> step) {
        steps.put(new Key(type, fromVersion), step);
        return this;
    }

    public RawEvent upcast(RawEvent raw) {
        var current = raw;
        UnaryOperator<Map<String, String>> step;
        while ((step = steps.get(new Key(current.type(), current.schemaVersion()))) != null) {
            // each step gets a mutable copy so a migration cannot corrupt the stored original
            current = new RawEvent(current.type(), current.schemaVersion() + 1, step.apply(new HashMap<>(current.data())));
        }
        return current;
    }

    /** Deposited v1 used the key "amt" and had no source; v2 renames it and adds source. */
    public static EventUpcaster standard() {
        return new EventUpcaster().register("Deposited", 1, d -> {
            d.put("amount", d.remove("amt"));
            d.put("source", "UNKNOWN"); // an explicit default, so "we do not know" is visible downstream
            return d;
        });
    }
}
