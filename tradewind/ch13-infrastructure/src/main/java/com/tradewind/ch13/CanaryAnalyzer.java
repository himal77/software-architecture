package com.tradewind.ch13;

/**
 * Decides what to do with a canary release by comparing its error rate with the baseline running the old version
 * at the same time. Comparing against a live baseline (not a fixed threshold) cancels out noise that affects both,
 * such as a downstream outage. A minimum sample size stops us promoting on "0 errors out of 12 requests", which
 * says almost nothing; the slack stops us rolling back on a difference that is just random variation.
 */
public final class CanaryAnalyzer {
    public enum Decision { PROMOTE, ROLLBACK, WAIT }

    public record Verdict(Decision decision, String reason) {}

    private final long minCanarySamples;
    private final double maxRelativeIncrease; // 1.5 = canary may be at most 50% worse than baseline
    private final double absoluteSlack;       // tolerated absolute difference, e.g. 0.001 = 0.1 percentage points

    public CanaryAnalyzer(long minCanarySamples, double maxRelativeIncrease, double absoluteSlack) {
        this.minCanarySamples = minCanarySamples;
        this.maxRelativeIncrease = maxRelativeIncrease;
        this.absoluteSlack = absoluteSlack;
    }

    public Verdict analyze(long baselineErrors, long baselineTotal, long canaryErrors, long canaryTotal) {
        if (canaryTotal < minCanarySamples)
            return new Verdict(Decision.WAIT, "only " + canaryTotal + " canary requests, need " + minCanarySamples);
        if (baselineTotal < minCanarySamples)
            return new Verdict(Decision.WAIT, "baseline sample too small to compare against");

        double baseline = (double) baselineErrors / baselineTotal;
        double canary = (double) canaryErrors / canaryTotal;
        double allowed = baseline * maxRelativeIncrease + absoluteSlack;
        if (canary > allowed)
            return new Verdict(Decision.ROLLBACK, String.format("canary error rate %.4f exceeds allowed %.4f (baseline %.4f)", canary, allowed, baseline));
        return new Verdict(Decision.PROMOTE, String.format("canary error rate %.4f within allowed %.4f", canary, allowed));
    }
}
