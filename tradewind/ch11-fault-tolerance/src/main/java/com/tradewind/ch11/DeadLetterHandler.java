package com.tradewind.ch11;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * A poison message (one that always fails) must not block the queue behind it or be retried forever.
 * After a bounded number of attempts it is parked in a dead-letter queue WITH the reason, so a human or a
 * fixed deployment can inspect and redrive it later. Nothing is silently dropped.
 */
public final class DeadLetterHandler {

    public record DeadLetter(String message, int attempts, String reason) {}

    private final Consumer<String> handler;
    private final int maxAttempts;
    private final List<DeadLetter> deadLetters = new ArrayList<>();

    public DeadLetterHandler(Consumer<String> handler, int maxAttempts) {
        this.handler = handler;
        this.maxAttempts = maxAttempts;
    }

    /** @return true if processed, false if it was dead-lettered */
    public boolean process(String message) {
        String reason = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                handler.accept(message);
                return true;
            } catch (RuntimeException e) {
                reason = e.getClass().getSimpleName() + ": " + e.getMessage();
            }
        }
        deadLetters.add(new DeadLetter(message, maxAttempts, reason));
        return false;
    }

    public List<DeadLetter> deadLetters() { return List.copyOf(deadLetters); }

    /** After the bug is fixed: try everything again; whatever still fails goes back to the DLQ. */
    public int redrive() {
        var batch = List.copyOf(deadLetters);
        deadLetters.clear();
        int ok = 0;
        for (var dl : batch) {
            if (process(dl.message())) ok++;
        }
        return ok;
    }
}
