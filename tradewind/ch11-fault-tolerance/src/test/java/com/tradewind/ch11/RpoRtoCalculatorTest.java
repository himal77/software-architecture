package com.tradewind.ch11;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class RpoRtoCalculatorTest {

    @Test
    void nightlyBackupMeansUpToADayOfDataLoss() {
        var plan = RpoRtoCalculator.fromBackups(Duration.ofHours(24), Duration.ofMinutes(10),
                Duration.ofHours(2), Duration.ofMinutes(20));

        assertThat(plan.rpo()).isEqualTo(Duration.ofHours(24));
        assertThat(plan.rto()).isEqualTo(Duration.ofMinutes(150));
    }

    @Test
    void nightlyBackupsCannotMeetAFifteenMinuteRpo() {
        var plan = RpoRtoCalculator.fromBackups(Duration.ofHours(24), Duration.ofMinutes(10),
                Duration.ofHours(2), Duration.ofMinutes(20));

        assertThat(plan.meets(Duration.ofMinutes(15), Duration.ofHours(4))).isFalse();
    }

    @Test
    void replicationToAHotStandbyGivesSecondsOfRpoAndMinutesOfRto() {
        var plan = RpoRtoCalculator.fromReplication(Duration.ofSeconds(5), Duration.ofMinutes(1), Duration.ofMinutes(2));

        assertThat(plan.rpo()).isEqualTo(Duration.ofSeconds(5));
        assertThat(plan.rto()).isEqualTo(Duration.ofMinutes(3));
        assertThat(plan.meets(Duration.ofMinutes(15), Duration.ofMinutes(5))).isTrue();
    }

    @Test
    void bothTargetsMustBeMet() {
        var fastRestoreSlowBackup = RpoRtoCalculator.fromBackups(Duration.ofHours(1), Duration.ofMinutes(1),
                Duration.ofMinutes(5), Duration.ofMinutes(1));

        assertThat(fastRestoreSlowBackup.meets(Duration.ofHours(1), Duration.ofMinutes(10))).isTrue();
        assertThat(fastRestoreSlowBackup.meets(Duration.ofMinutes(30), Duration.ofMinutes(10))).isFalse(); // RPO fails
        assertThat(fastRestoreSlowBackup.meets(Duration.ofHours(1), Duration.ofMinutes(5))).isFalse();      // RTO fails
    }
}
