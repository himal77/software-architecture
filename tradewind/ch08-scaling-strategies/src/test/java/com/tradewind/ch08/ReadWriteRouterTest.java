package com.tradewind.ch08;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class ReadWriteRouterTest {

    @Test
    void readsWithoutPriorWritesGoToReplicasRoundRobin() {
        var r = new ReadWriteRouter(List.of("r1", "r2"));
        assertThat(r.read("anon")).isEqualTo("r1");
        assertThat(r.read("anon")).isEqualTo("r2");
        assertThat(r.read("anon")).isEqualTo("r1");
    }

    @Test
    void readYourWritesFallsBackToPrimaryWhileReplicasAreBehind() {
        var r = new ReadWriteRouter(List.of("r1", "r2"));
        long token = r.write("alice");
        assertThat(r.read("alice")).isEqualTo(ReadWriteRouter.PRIMARY);
        // Another session never wrote, so it is allowed to read (slightly stale) replicas.
        assertThat(r.read("bob")).startsWith("r");

        r.replicaApplied("r1", token);
        assertThat(r.read("alice")).isEqualTo("r1"); // only the caught-up replica qualifies
        assertThat(r.read("alice")).isEqualTo("r1");
    }

    @Test
    void sessionReturnsToReplicasOnceAllHaveCaughtUp() {
        var r = new ReadWriteRouter(List.of("r1", "r2"));
        long token = r.write("alice");
        r.replicaApplied("r1", token);
        r.replicaApplied("r2", token);
        assertThat(List.of(r.read("alice"), r.read("alice"))).containsExactlyInAnyOrder("r1", "r2");
    }

    @Test
    void laterWriteRaisesTheBarAgain() {
        var r = new ReadWriteRouter(List.of("r1"));
        long t1 = r.write("alice");
        r.replicaApplied("r1", t1);
        assertThat(r.read("alice")).isEqualTo("r1");
        r.write("alice");
        assertThat(r.read("alice")).isEqualTo(ReadWriteRouter.PRIMARY);
    }

    @Test
    void lagIsMeasuredInLogPositionsAndAppliedNeverMovesBackwards() {
        var r = new ReadWriteRouter(List.of("r1"));
        r.write("a"); r.write("b"); r.write("c");
        assertThat(r.lag("r1")).isEqualTo(3);
        r.replicaApplied("r1", 2);
        r.replicaApplied("r1", 1); // out-of-order/stale report must be ignored
        assertThat(r.lag("r1")).isEqualTo(1);
    }
}
