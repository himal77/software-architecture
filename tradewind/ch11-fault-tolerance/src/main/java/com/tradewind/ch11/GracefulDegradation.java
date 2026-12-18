package com.tradewind.ch11;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * Keep serving a reduced product instead of an error page. Two levers:
 * <ul>
 *   <li>quotes fall back to the last known price, but only while it is young enough and ALWAYS flagged
 *       stale, so the UI can say "delayed" and an order engine can refuse to trade on it;</li>
 *   <li>a feature-flag style read-only switch lets operators stop writes (orders) while reads keep working.</li>
 * </ul>
 */
public final class GracefulDegradation {

    public interface QuoteSource {
        BigDecimal fetch(String symbol) throws Exception;
    }

    public record Quote(String symbol, BigDecimal price, Instant asOf, boolean stale) {}

    public static class ServiceUnavailableException extends RuntimeException {
        public ServiceUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    public static class ReadOnlyModeException extends RuntimeException {
        public ReadOnlyModeException() {
            super("platform is in read-only mode");
        }
    }

    private final Clock clock;
    private final QuoteSource live;
    private final Duration maxStaleness;
    private final Map<String, Quote> cache = new HashMap<>();
    private volatile boolean readOnly;

    public GracefulDegradation(Clock clock, QuoteSource live, Duration maxStaleness) {
        this.clock = clock;
        this.live = live;
        this.maxStaleness = maxStaleness;
    }

    public Quote quote(String symbol) {
        try {
            var fresh = new Quote(symbol, live.fetch(symbol), clock.instant(), false);
            cache.put(symbol, fresh);
            return fresh;
        } catch (Exception e) {
            var cached = cache.get(symbol);
            // a bounded fallback: an hours-old price shown as current is worse than an honest error
            if (cached != null && Duration.between(cached.asOf(), clock.instant()).compareTo(maxStaleness) <= 0) {
                return new Quote(symbol, cached.price(), cached.asOf(), true);
            }
            throw new ServiceUnavailableException("no live or sufficiently recent quote for " + symbol, e);
        }
    }

    public void setReadOnly(boolean value) { this.readOnly = value; }

    /** Guard every write path with this; reads never call it. */
    public void requireWritable() {
        if (readOnly) throw new ReadOnlyModeException();
    }
}
