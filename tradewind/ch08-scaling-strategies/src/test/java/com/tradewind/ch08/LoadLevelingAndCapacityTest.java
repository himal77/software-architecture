package com.tradewind.ch08;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Collections;
import org.junit.jupiter.api.Test;

class LoadLevelingAndCapacityTest {

    @Test
    void queueAbsorbsSpikeAndDrainsAtFixedRate() {
        var q = new LoadLevelingQueue(100, 10_000);
        var result = q.run(new int[] {0, 0, 1000}); // 1000 requests land in a single tick

        assertThat(result.maxDepth()).isEqualTo(1000);
        assertThat(result.rejected()).isZero();
        // The consumer never exceeds its sustainable rate, however sharp the spike was.
        assertThat(Collections.max(result.processedPerTick())).isEqualTo(100);
        assertThat(result.processedPerTick().stream().mapToInt(Integer::intValue).sum()).isEqualTo(1000);
        assertThat(result.ticksUntilEmpty()).isEqualTo(12); // 2 idle ticks + 10 ticks of draining
    }

    @Test
    void boundedQueueShedsExcessInsteadOfGrowingForever() {
        var q = new LoadLevelingQueue(100, 500);
        var result = q.run(new int[] {1000});
        assertThat(result.rejected()).isEqualTo(500);
        assertThat(result.maxDepth()).isEqualTo(500);
    }

    @Test
    void sustainedOverloadIsNotFixedByAQueue() {
        // Arrivals 150/tick vs drain 100/tick: the queue only delays the problem, then it fills.
        var q = new LoadLevelingQueue(100, 300);
        for (int i = 0; i < 20; i++) q.tick(150);
        var result = q.run(new int[0]);
        assertThat(result.rejected()).isGreaterThan(0);
    }

    @Test
    void replicasIncludeUtilisationHeadroomAndNPlusOne() {
        // 3000 QPS peak, 500 QPS/instance measured, plan for 70% => ceil(3000/350)=9, +1 spare
        assertThat(CapacityPlanner.replicas(3000, 500, 0.7, 1)).isEqualTo(10);
        // Without headroom the naive answer is wrong: 6 instances would run at 100%.
        assertThat(CapacityPlanner.replicas(3000, 500, 1.0, 0)).isEqualTo(6);
    }

    @Test
    void nPlusOneSurvivesLosingOneInstance() {
        int n = CapacityPlanner.replicas(3000, 500, 0.7, 1);
        assertThat(CapacityPlanner.utilisationAfterLoss(3000, 500, n, 1)).isLessThanOrEqualTo(0.7);
        // With no spare, losing one instance pushes survivors over the target.
        int noSpare = CapacityPlanner.replicas(3000, 500, 0.7, 0);
        assertThat(CapacityPlanner.utilisationAfterLoss(3000, 500, noSpare, 1)).isGreaterThan(0.7);
    }

    @Test
    void invalidInputsAreRejected() {
        assertThatThrownBy(() -> CapacityPlanner.replicas(100, 0, 0.7, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CapacityPlanner.replicas(100, 10, 1.5, 1)).isInstanceOf(IllegalArgumentException.class);
    }
}
