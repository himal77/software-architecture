package com.tradewind.ch12;

import java.util.Optional;

/**
 * Per-request context (correlation id, optional trace id) carried implicitly so no method signature needs a
 * "requestId" parameter. ThreadLocal is used because ScopedValue is still a preview API in Java 21; on newer JDKs
 * prefer ScopedValue (immutable, auto-scoped, safe with virtual-thread fan-out). The scope is a try-with-resources
 * so a pooled thread can never leak one request's id into the next request.
 */
public final class CorrelationContext {
    public record Ctx(String correlationId, String traceId) {}

    private static final ThreadLocal<Ctx> CURRENT = new ThreadLocal<>();

    private CorrelationContext() {}

    public static Scope open(String correlationId, String traceId) {
        Ctx previous = CURRENT.get();
        CURRENT.set(new Ctx(correlationId, traceId));
        return () -> { if (previous == null) CURRENT.remove(); else CURRENT.set(previous); }; // restore, supports nesting
    }

    public static Scope open(String correlationId) { return open(correlationId, null); }

    public static Optional<Ctx> current() { return Optional.ofNullable(CURRENT.get()); }

    @FunctionalInterface
    public interface Scope extends AutoCloseable {
        @Override void close();
    }
}
