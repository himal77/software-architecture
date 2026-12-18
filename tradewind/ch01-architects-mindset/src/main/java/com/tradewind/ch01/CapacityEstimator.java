package com.tradewind.ch01;

/**
 * Back-of-envelope capacity maths (the Day 2 "5-step framework", step 2) as code.
 *
 * @param dailyActiveUsers   users per day
 * @param requestsPerUserDay requests each active user makes per day
 * @param readWriteRatio     reads per write, e.g. 100 means 100:1
 * @param bytesPerWrite      payload stored per write
 * @param retentionYears     how long data is kept
 * @param peakFactor         peak traffic / average traffic (commonly 2-10)
 */
public record CapacityEstimator(long dailyActiveUsers, double requestsPerUserDay, double readWriteRatio,
                                long bytesPerWrite, int retentionYears, double peakFactor) {

    private static final double SECONDS_PER_DAY = 86_400d;
    private static final double DAYS_PER_YEAR = 365d;

    public CapacityEstimator {
        if (dailyActiveUsers <= 0 || requestsPerUserDay <= 0 || readWriteRatio < 0
                || bytesPerWrite <= 0 || retentionYears <= 0 || peakFactor < 1) {
            throw new IllegalArgumentException("all inputs must be positive (peakFactor >= 1)");
        }
    }

    public double totalRequestsPerDay() {
        return dailyActiveUsers * requestsPerUserDay;
    }

    public double averageQps() {
        return totalRequestsPerDay() / SECONDS_PER_DAY;
    }

    public double peakQps() {
        return averageQps() * peakFactor;
    }

    /** Writes are 1 part in (ratio + 1) of all requests. */
    public double averageWriteQps() {
        return averageQps() / (readWriteRatio + 1);
    }

    public double averageReadQps() {
        return averageQps() - averageWriteQps();
    }

    public double storageBytesPerYear() {
        return averageWriteQps() * SECONDS_PER_DAY * DAYS_PER_YEAR * bytesPerWrite;
    }

    public double totalStorageBytes() {
        return storageBytesPerYear() * retentionYears;
    }

    /** Average outbound bandwidth if every read returns bytesPerWrite bytes. */
    public double readBandwidthBytesPerSecond() {
        return averageReadQps() * bytesPerWrite;
    }
}
