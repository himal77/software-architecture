package com.tradewind.ch07;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ConsumerGroupTest {

    private static PartitionedLog<Integer> logWith(int partitions, int records) {
        var log = new PartitionedLog<Integer>(partitions);
        for (int i = 0; i < records; i++) log.append("k" + i, i);
        return log;
    }

    private static void assertEachPartitionOwnedExactlyOnce(ConsumerGroup<Integer> g, int partitions, String... members) {
        List<Integer> all = new ArrayList<>();
        for (String m : members) all.addAll(g.assignmentOf(m));
        assertThat(all).as("no partition owned twice, none orphaned")
                .doesNotHaveDuplicates()
                .containsExactlyInAnyOrder(java.util.stream.IntStream.range(0, partitions).boxed().toArray(Integer[]::new));
    }

    @Test
    void partitionsAreSplitAcrossMembersWithSingleOwner() {
        var g = new ConsumerGroup<>(logWith(6, 0));
        g.join("A");
        g.join("B");
        g.join("C");
        assertEachPartitionOwnedExactlyOnce(g, 6, "A", "B", "C");
        assertThat(g.assignmentOf("A")).hasSize(2);
    }

    @Test
    void rebalanceReassignsLeftMembersPartitionsWithoutDoubleOwnership() {
        var g = new ConsumerGroup<>(logWith(6, 0));
        g.join("A");
        g.join("B");
        g.join("C");
        int before = g.rebalanceCount();

        g.leave("B");

        assertThat(g.rebalanceCount()).isEqualTo(before + 1);
        assertThat(g.assignmentOf("B")).isEmpty();
        assertEachPartitionOwnedExactlyOnce(g, 6, "A", "C");
    }

    @Test
    void membersBeyondPartitionCountSitIdle() {
        var g = new ConsumerGroup<>(logWith(2, 0));
        g.join("A");
        g.join("B");
        g.join("C");
        assertThat(g.assignmentOf("C")).isEmpty(); // parallelism is capped by partitions
        assertEachPartitionOwnedExactlyOnce(g, 2, "A", "B", "C");
    }

    @Test
    void pollAdvancesPositionSoRecordsAreNotHandedOutTwice() {
        var g = new ConsumerGroup<>(logWith(1, 5));
        g.join("A");
        assertThat(g.poll("A", 10)).hasSize(5);
        assertThat(g.poll("A", 10)).isEmpty();
    }

    @Test
    void crashBeforeCommitCausesRedelivery() {
        var g = new ConsumerGroup<>(logWith(1, 3));
        g.join("A");
        List<LogRecord<Integer>> first = g.poll("A", 10); // processed, but never committed
        g.crash("A");

        g.join("B");
        List<LogRecord<Integer>> second = g.poll("B", 10);

        assertThat(second).as("at-least-once: same records delivered again").isEqualTo(first);
    }

    @Test
    void commitBeforeCrashPreventsRedelivery() {
        var log = logWith(1, 3);
        var g = new ConsumerGroup<>(log);
        g.join("A");
        g.poll("A", 10);
        g.commit("A");
        g.crash("A");
        log.append("k", 99);

        g.join("B");
        assertThat(g.poll("B", 10)).extracting(LogRecord::value).containsExactly(99);
    }

    @Test
    void partialCommitRedeliversOnlyTheUncommittedTail() {
        var g = new ConsumerGroup<>(logWith(1, 6));
        g.join("A");
        g.poll("A", 3);
        g.commit("A");        // 0..2 done
        g.poll("A", 3);       // 3..5 in flight
        g.crash("A");

        g.join("B");
        assertThat(g.poll("B", 10)).extracting(LogRecord::offset).containsExactly(3L, 4L, 5L);
    }

    @Test
    void lagIsEndOffsetMinusCommitted() {
        var g = new ConsumerGroup<>(logWith(1, 10));
        g.join("A");
        assertThat(g.lag()).isEqualTo(10);
        g.poll("A", 4);
        assertThat(g.lag()).as("polling does not reduce lag; committing does").isEqualTo(10);
        g.commit("A");
        assertThat(g.lag()).isEqualTo(6);
    }

    @Test
    void separateGroupsReadTheSameLogIndependently() {
        var log = logWith(1, 3);
        var g1 = new ConsumerGroup<>(log);
        var g2 = new ConsumerGroup<>(log);
        g1.join("x");
        g2.join("y");
        assertThat(g1.poll("x", 10)).hasSize(3);
        assertThat(g2.poll("y", 10)).hasSize(3); // pub/sub behaviour between groups, queue behaviour within one
    }
}
