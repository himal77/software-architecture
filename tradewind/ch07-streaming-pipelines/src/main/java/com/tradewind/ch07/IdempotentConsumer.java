package com.tradewind.ch07;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Makes at-least-once delivery behave like exactly-once PROCESSING by remembering which event ids were already
 * handled and skipping repeats.
 *
 * <p>"Exactly-once delivery" does not exist over an unreliable network; what systems offer is at-least-once
 * delivery plus idempotent effects. This class is the second half of that sentence.
 *
 * <p>Production caveats, deliberately visible here:
 * <ul>
 *   <li>The dedupe record and the side effect must commit TOGETHER (same DB transaction, or a unique key on the
 *       target table). Otherwise a crash between them re-opens the duplicate window.</li>
 *   <li>The id set must be bounded in real life (TTL or a retention window matching the topic's retention),
 *       otherwise it grows forever.</li>
 * </ul>
 */
public final class IdempotentConsumer<V> {
    private final Function<V, String> idOf;
    private final Consumer<V> effect;
    private final Set<String> processed = new HashSet<>();
    private int duplicatesSkipped;

    public IdempotentConsumer(Function<V, String> idOf, Consumer<V> effect) {
        this.idOf = idOf;
        this.effect = effect;
    }

    /** @return true if the effect ran, false if this id was seen before. */
    public synchronized boolean handle(V value) {
        String id = idOf.apply(value);
        if (processed.contains(id)) {
            duplicatesSkipped++;
            return false;
        }
        effect.accept(value);
        processed.add(id); // after the effect: if the effect throws, the event is retried rather than lost
        return true;
    }

    public synchronized int duplicatesSkipped() {
        return duplicatesSkipped;
    }
}
