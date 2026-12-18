package com.tradewind.ch08;

/**
 * Back-of-envelope replica sizing. Never plan to run instances at 100%: latency climbs steeply near
 * saturation, so we plan for a target utilisation (e.g. 70%). Then add N+1 so losing one instance
 * (deploy, crash, AZ blip) does not push the rest over the edge.
 */
public final class CapacityPlanner {
    private CapacityPlanner() {}

    /**
     * @param peakQps           expected peak load
     * @param perInstanceQps    measured max throughput of ONE instance (from a load test, not a guess)
     * @param targetUtilisation fraction of that throughput we are willing to use, e.g. 0.7
     * @param spares            extra instances for redundancy (1 = N+1)
     */
    public static int replicas(double peakQps, double perInstanceQps, double targetUtilisation, int spares) {
        if (peakQps < 0 || perInstanceQps <= 0 || targetUtilisation <= 0 || targetUtilisation > 1 || spares < 0) {
            throw new IllegalArgumentException("invalid capacity inputs");
        }
        int needed = (int) Math.ceil(peakQps / (perInstanceQps * targetUtilisation));
        return Math.max(1, needed) + spares;
    }

    /** Utilisation of each survivor when {@code lost} of {@code replicas} instances are gone. */
    public static double utilisationAfterLoss(double peakQps, double perInstanceQps, int replicas, int lost) {
        int left = replicas - lost;
        if (left <= 0) return Double.POSITIVE_INFINITY;
        return peakQps / (perInstanceQps * left);
    }
}
