package com.tradewind.ch10;

import java.util.Map;

/**
 * What is actually persisted: a type name, a schema version and a flat payload. Stored events are immutable
 * history, so old shapes live forever and must be migrated at READ time (see {@link EventUpcaster}).
 */
public record RawEvent(String type, int schemaVersion, Map<String, String> data) {
    public RawEvent {
        data = Map.copyOf(data);
    }
}
