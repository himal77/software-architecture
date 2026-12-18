package com.tradewind.ch10;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Append-only, in-memory event store. Two guarantees matter: events are never changed, and an append is
 * accepted only if the caller saw the latest version of the stream (optimistic concurrency), so two
 * concurrent commands cannot both decide against the same stale state.
 */
public final class EventStore {

    private record Ref(String streamId, long version) {}

    private final EventCodec codec;
    private final Map<String, List<RawEvent>> streams = new LinkedHashMap<>();
    private final List<Ref> globalOrder = new ArrayList<>();
    private final List<Consumer<StoredEvent>> subscribers = new ArrayList<>();

    public EventStore(EventCodec codec) {
        this.codec = codec;
    }

    public synchronized void subscribe(Consumer<StoredEvent> subscriber) {
        subscribers.add(subscriber);
    }

    /** @return the new stream version */
    public long append(String streamId, long expectedVersion, List<WalletEvent> events) {
        return appendRaw(streamId, expectedVersion, events.stream().map(codec::encode).toList());
    }

    /** Also used by tests to plant legacy (old schema) history exactly as it would sit on disk. */
    public synchronized long appendRaw(String streamId, long expectedVersion, List<RawEvent> raws) {
        var stream = streams.computeIfAbsent(streamId, k -> new ArrayList<>());
        if (stream.size() != expectedVersion) {
            throw new ConcurrencyException(streamId, expectedVersion, stream.size());
        }
        var published = new ArrayList<StoredEvent>();
        for (var raw : raws) {
            stream.add(raw);
            globalOrder.add(new Ref(streamId, stream.size()));
            published.add(new StoredEvent(streamId, stream.size(), codec.decode(raw)));
        }
        // publish only after the commit, so a subscriber never sees an event that was rejected
        for (var s : subscribers) {
            published.forEach(s);
        }
        return stream.size();
    }

    public synchronized long currentVersion(String streamId) {
        var s = streams.get(streamId);
        return s == null ? 0 : s.size();
    }

    /** Events strictly after {@code afterVersion}. */
    public synchronized List<StoredEvent> read(String streamId, long afterVersion) {
        var s = streams.getOrDefault(streamId, List.of());
        var out = new ArrayList<StoredEvent>();
        for (int i = (int) afterVersion; i < s.size(); i++) {
            out.add(new StoredEvent(streamId, i + 1, codec.decode(s.get(i))));
        }
        return out;
    }

    /** Every event of every stream in commit order; the input for rebuilding a projection from scratch. */
    public synchronized List<StoredEvent> readAll() {
        var out = new ArrayList<StoredEvent>();
        for (var ref : globalOrder) {
            out.add(new StoredEvent(ref.streamId(), ref.version(),
                    codec.decode(streams.get(ref.streamId()).get((int) ref.version() - 1))));
        }
        return out;
    }
}
