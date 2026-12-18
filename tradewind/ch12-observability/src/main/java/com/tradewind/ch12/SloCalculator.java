package com.tradewind.ch12;

import java.time.Duration;

/**
 * Availability SLO maths. SLI = good events / valid events. The error budget is 1 - objective: a 99.9% SLO
 * explicitly allows 0.1% of requests (about 43.2 minutes per 30 days) to fail, and that allowance is what funds
 * releases and experiments. Burn rate is how many times faster than "exactly on budget" we are spending it.
 */
public record SloCalculator(double objective) {
    public SloCalculator {
        if (objective <= 0 || objective >= 1) throw new IllegalArgumentException("objective must be in (0,1)");
    }

    public double errorBudget() { return 1 - objective; }

    public double sli(long good, long total) {
        if (total == 0) return 1.0; // no traffic, no failures; alert on absence of traffic separately
        return (double) good / total;
    }

    /** Fraction of the budget left for the period (1.0 = untouched, 0 = spent, negative = SLO violated). */
    public double budgetRemaining(long good, long total) {
        if (total == 0) return 1.0;
        double allowedBad = total * errorBudget();
        double bad = total - good;
        return 1 - bad / allowedBad;
    }

    /** Observed error ratio divided by the allowed error ratio. 1.0 = spending exactly the whole budget by period end. */
    public double burnRate(double errorRatio) { return errorRatio / errorBudget(); }

    /** Share of the whole-period budget consumed if the given burn rate lasts for 'window'. */
    public static double budgetConsumed(double burnRate, Duration window, Duration period) {
        return burnRate * window.toSeconds() / (double) period.toSeconds();
    }

    public Duration allowedDowntime(Duration period) {
        return Duration.ofSeconds(Math.round(period.toSeconds() * errorBudget()));
    }
}
