package com.tradewind.ch01;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;

class CapacityEstimatorTest {

    // 1M daily users x 10 requests = 10M requests/day ~ 116 QPS: "the 10M/day ~ 100 QPS" rule of thumb
    private final CapacityEstimator estimator =
            new CapacityEstimator(1_000_000, 10, 100, 500, 5, 5);

    @Test
    void tenMillionRequestsPerDayIsAboutOneHundredQps() {
        assertThat(estimator.totalRequestsPerDay()).isEqualTo(10_000_000);
        assertThat(estimator.averageQps()).isCloseTo(115.7, within(0.1));
    }

    @Test
    void peakIsAverageTimesPeakFactor() {
        assertThat(estimator.peakQps()).isCloseTo(estimator.averageQps() * 5, within(0.001));
    }

    @Test
    void readWriteRatioSplitsTraffic() {
        // 100:1 means 1 write in every 101 requests
        assertThat(estimator.averageWriteQps()).isCloseTo(115.7 / 101, within(0.01));
        assertThat(estimator.averageReadQps() + estimator.averageWriteQps())
                .isCloseTo(estimator.averageQps(), within(1e-9));
    }

    @Test
    void storageGrowsLinearlyWithRetention() {
        // ~99k writes/day x 500 B ~ 50 MB/day ~ 18 GB/year ~ 90 GB over 5 years
        assertThat(estimator.storageBytesPerYear() / 1e9).isCloseTo(18.0, within(0.5));
        assertThat(estimator.totalStorageBytes()).isCloseTo(estimator.storageBytesPerYear() * 5, within(1.0));
    }

    @Test
    void rejectsNonsenseInputs() {
        assertThatThrownBy(() -> new CapacityEstimator(0, 10, 100, 500, 5, 5))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CapacityEstimator(1, 10, 100, 500, 5, 0.5))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
