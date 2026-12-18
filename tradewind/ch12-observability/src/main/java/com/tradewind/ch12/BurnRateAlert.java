package com.tradewind.ch12;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Multi-window, multi-burn-rate alerting (Google SRE Workbook, "Alerting on SLOs").
 * A rule fires only when BOTH windows exceed the threshold: the long window proves it is significant,
 * the short window proves it is still happening (so the alert resets quickly after recovery instead of paging
 * for an hour about something already fixed). Fast burns page; slow burns open tickets.
 */
public final class BurnRateAlert {
    public enum Severity { PAGE, TICKET }

    public record Rule(double burnRate, Duration longWindow, Duration shortWindow, Severity severity) {}

    /** Thresholds for a 30-day period: 2% budget in 1h, 5% in 6h, 10% in 3d. */
    public static final List<Rule> DEFAULT_RULES = List.of(
            new Rule(14.4, Duration.ofHours(1), Duration.ofMinutes(5), Severity.PAGE),
            new Rule(6, Duration.ofHours(6), Duration.ofMinutes(30), Severity.PAGE),
            new Rule(1, Duration.ofDays(3), Duration.ofHours(6), Severity.TICKET));

    private final SloCalculator slo;
    private final List<Rule> rules;

    public BurnRateAlert(SloCalculator slo, List<Rule> rules) {
        this.slo = slo;
        this.rules = List.copyOf(rules);
    }

    /** @param errorRatioForWindow error ratio (bad/total) measured over the given trailing window */
    public List<Rule> firing(Function<Duration, Double> errorRatioForWindow) {
        List<Rule> out = new ArrayList<>();
        for (Rule r : rules) {
            double longBurn = slo.burnRate(errorRatioForWindow.apply(r.longWindow()));
            double shortBurn = slo.burnRate(errorRatioForWindow.apply(r.shortWindow()));
            if (longBurn >= r.burnRate() && shortBurn >= r.burnRate()) out.add(r);
        }
        return out;
    }
}
