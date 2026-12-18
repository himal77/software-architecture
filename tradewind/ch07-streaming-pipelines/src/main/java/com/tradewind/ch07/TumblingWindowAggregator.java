package com.tradewind.ch07;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Builds OHLC candles per symbol from trade events using EVENT time, a watermark and allowed lateness.
 *
 * <p>Concepts, in the order the code applies them:
 * <ol>
 *   <li><b>Event time, not processing time.</b> A trade belongs to the minute it happened in, even if it
 *       arrives 20 seconds late. Using arrival time would make candles depend on network jitter and would give
 *       different results when the same stream is replayed.</li>
 *   <li><b>Tumbling windows</b>: fixed, non-overlapping [start, end) intervals aligned to the epoch.</li>
 *   <li><b>Watermark</b> = highest event time seen minus {@code maxOutOfOrderness}. It is the system's claim "I
 *       do not expect events older than this any more". When the watermark passes a window's end, the window is
 *       FIRED (its candle is emitted).</li>
 *   <li><b>Allowed lateness</b>: after firing we keep the window's state for a while. A late event inside that
 *       grace period updates the candle and re-emits it (a correction). Once the watermark passes
 *       end + allowedLateness the state is dropped and any later straggler goes to the side output, so it is
 *       never silently lost (it can be audited or fed to a batch correction job).</li>
 * </ol>
 * Lateness of an event is judged against the watermark BEFORE that event advances it, matching how stream
 * processors treat the watermark as a statement about the past.
 */
public final class TumblingWindowAggregator {

    /** One output: a candle, and whether it corrects a candle that was already emitted. */
    public record Emission(Candle candle, boolean correction) {}

    private static final class State {
        final String symbol;
        final Instant start;
        Instant openTime;
        Instant closeTime;
        BigDecimal open;
        BigDecimal high;
        BigDecimal low;
        BigDecimal close;
        long volume;
        int count;
        boolean fired;

        State(String symbol, Instant start) {
            this.symbol = symbol;
            this.start = start;
        }

        void add(TradeEvent e) {
            // open/close are defined by EVENT time, so arrival order must not matter.
            if (openTime == null || e.eventTime().isBefore(openTime)) {
                openTime = e.eventTime();
                open = e.price();
            }
            if (closeTime == null || !e.eventTime().isBefore(closeTime)) {
                closeTime = e.eventTime();
                close = e.price();
            }
            high = high == null ? e.price() : high.max(e.price());
            low = low == null ? e.price() : low.min(e.price());
            volume += e.quantity();
            count++;
        }

        Candle snapshot(Duration size) {
            return new Candle(symbol, start, start.plus(size), open, high, low, close, volume, count);
        }
    }

    private final Duration windowSize;
    private final Duration maxOutOfOrderness;
    private final Duration allowedLateness;
    private final Map<String, State> windows = new HashMap<>(); // key: symbol + "@" + windowStartMillis
    private final List<TradeEvent> sideOutput = new ArrayList<>();
    private Instant watermark = Instant.MIN;
    private Instant maxEventTime = Instant.MIN;

    public TumblingWindowAggregator(Duration windowSize, Duration maxOutOfOrderness, Duration allowedLateness) {
        if (windowSize.isZero() || windowSize.isNegative()) throw new IllegalArgumentException("window must be positive");
        this.windowSize = windowSize;
        this.maxOutOfOrderness = maxOutOfOrderness;
        this.allowedLateness = allowedLateness;
    }

    public List<Emission> accept(TradeEvent e) {
        List<Emission> out = new ArrayList<>();
        Instant start = windowStart(e.eventTime());
        Instant end = start.plus(windowSize);

        // Too late: the window's state has been purged. Divert, never drop silently.
        if (watermark != Instant.MIN && !watermark.isBefore(end.plus(allowedLateness))) {
            sideOutput.add(e);
            return out;
        }

        State s = windows.computeIfAbsent(e.symbol() + "@" + start.toEpochMilli(), k -> new State(e.symbol(), start));
        boolean alreadyFired = s.fired;
        s.add(e);
        if (alreadyFired) {
            out.add(new Emission(s.snapshot(windowSize), true)); // late but allowed: correct the candle
        } else if (!watermark.isBefore(end)) {
            // Late event for a window we never saw (so it never fired) but still inside the grace period.
            s.fired = true;
            out.add(new Emission(s.snapshot(windowSize), false));
        }

        if (e.eventTime().isAfter(maxEventTime)) {
            maxEventTime = e.eventTime();
            watermark = maxEventTime.minus(maxOutOfOrderness);
            out.addAll(fireAndPurge());
        }
        return out;
    }

    /** End of stream: push the watermark to infinity so every open window fires. */
    public List<Emission> flush() {
        watermark = Instant.MAX;
        return fireAndPurge();
    }

    public Instant watermark() {
        return watermark;
    }

    /** Events that arrived after their window was closed for good. */
    public List<TradeEvent> sideOutput() {
        return List.copyOf(sideOutput);
    }

    public int openWindowCount() {
        return windows.size();
    }

    private List<Emission> fireAndPurge() {
        List<Emission> out = new ArrayList<>();
        for (Iterator<State> it = windows.values().iterator(); it.hasNext(); ) {
            State s = it.next();
            Instant end = s.start.plus(windowSize);
            if (!s.fired && !watermark.isBefore(end)) {
                s.fired = true;
                out.add(new Emission(s.snapshot(windowSize), false));
            }
            if (watermark == Instant.MAX || !watermark.isBefore(end.plus(allowedLateness))) {
                it.remove(); // bounded state: without purging, memory grows with every window ever seen
            }
        }
        out.sort(java.util.Comparator.comparing((Emission x) -> x.candle().windowStart())
                .thenComparing(x -> x.candle().symbol()));
        return out;
    }

    private Instant windowStart(Instant t) {
        long size = windowSize.toMillis();
        return Instant.ofEpochMilli(Math.floorDiv(t.toEpochMilli(), size) * size);
    }
}
