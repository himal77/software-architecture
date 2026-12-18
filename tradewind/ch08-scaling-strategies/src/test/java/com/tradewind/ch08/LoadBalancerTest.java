package com.tradewind.ch08;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class LoadBalancerTest {

    private static List<String> ids(LoadBalancer lb, int n) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < n; i++) out.add(lb.pick().id());
        return out;
    }

    @Test
    void roundRobinCyclesEvenly() {
        var lb = new RoundRobinBalancer(List.of(new Backend("a"), new Backend("b"), new Backend("c")));
        assertThat(ids(lb, 6)).containsExactly("a", "b", "c", "a", "b", "c");
    }

    @Test
    void unhealthyBackendIsSkipped() {
        var a = new Backend("a");
        var b = new Backend("b");
        var c = new Backend("c");
        b.markHealthy(false);
        var lb = new RoundRobinBalancer(List.of(a, b, c));
        assertThat(ids(lb, 4)).containsExactly("a", "c", "a", "c");
    }

    @Test
    void noHealthyBackendFailsLoudly() {
        var a = new Backend("a");
        a.markHealthy(false);
        assertThatThrownBy(() -> new RoundRobinBalancer(List.of(a)).pick())
                .isInstanceOf(NoHealthyBackendException.class);
        assertThatThrownBy(() -> new LeastConnectionsBalancer(List.of(a)).pick())
                .isInstanceOf(NoHealthyBackendException.class);
        assertThatThrownBy(() -> new WeightedRoundRobinBalancer(List.of(a)).pick())
                .isInstanceOf(NoHealthyBackendException.class);
    }

    @Test
    void smoothWeightedRoundRobinInterleavesInsteadOfBursting() {
        var lb = new WeightedRoundRobinBalancer(
                List.of(new Backend("a", 5), new Backend("b", 1), new Backend("c", 1)));
        // The canonical nginx sequence: same 5:1:1 ratio as naive WRR but without 5 hits in a row.
        assertThat(ids(lb, 7)).containsExactly("a", "a", "b", "a", "c", "a", "a");
    }

    @Test
    void weightedDistributionMatchesWeightsOverManyRequests() {
        var lb = new WeightedRoundRobinBalancer(
                List.of(new Backend("big", 6), new Backend("mid", 3), new Backend("small", 1)));
        Map<String, Integer> counts = new HashMap<>();
        ids(lb, 1000).forEach(id -> counts.merge(id, 1, Integer::sum));
        assertThat(counts).containsEntry("big", 600).containsEntry("mid", 300).containsEntry("small", 100);
    }

    @Test
    void weightedSkipsUnhealthyAndRenormalises() {
        var a = new Backend("a", 3);
        var b = new Backend("b", 1);
        var lb = new WeightedRoundRobinBalancer(List.of(a, b));
        a.markHealthy(false);
        assertThat(ids(lb, 5)).containsOnly("b");
    }

    @Test
    void leastConnectionsPicksTheIdlest() {
        var a = new Backend("a");
        var b = new Backend("b");
        var c = new Backend("c");
        a.open(); a.open(); a.open();
        b.open();
        // c has zero in-flight requests
        var lb = new LeastConnectionsBalancer(List.of(a, b, c));
        assertThat(lb.pick()).isSameAs(c);
        c.open(); c.open();
        assertThat(lb.pick()).isSameAs(b);
        b.close();
        assertThat(lb.pick()).isSameAs(b);
    }

    @Test
    void leastConnectionsAvoidsASlowNodeThatRoundRobinWouldKeepFeeding() {
        var slow = new Backend("slow");
        var fast = new Backend("fast");
        var lb = new LeastConnectionsBalancer(List.of(slow, fast));
        // 'slow' never completes its requests; 'fast' completes immediately.
        int toSlow = 0;
        for (int i = 0; i < 100; i++) {
            Backend b = lb.pick();
            b.open();
            if (b == slow) toSlow++; else b.close();
        }
        assertThat(toSlow).isLessThanOrEqualTo(1);
    }

    @Test
    void keyAffinityIsStickyAndIgnoresOtherKeys() {
        var lb = new IpHashBalancer(List.of(new Backend("a"), new Backend("b"), new Backend("c")));
        String first = lb.pick("10.0.0.7").id();
        for (int i = 0; i < 20; i++) assertThat(lb.pick("10.0.0.7").id()).isEqualTo(first);
    }

    @Test
    void whenANodeFailsOnlyItsKeysMove() {
        var a = new Backend("a");
        var b = new Backend("b");
        var c = new Backend("c");
        var lb = new IpHashBalancer(List.of(a, b, c));
        Map<String, String> before = new HashMap<>();
        for (int i = 0; i < 3000; i++) before.put("ip-" + i, lb.pick("ip-" + i).id());

        b.markHealthy(false);

        int moved = 0;
        for (var e : before.entrySet()) {
            String now = lb.pick(e.getKey()).id();
            assertThat(now).isNotEqualTo("b");
            if (!now.equals(e.getValue())) {
                moved++;
                assertThat(e.getValue()).as("only b's keys may move").isEqualTo("b");
            }
        }
        long onB = before.values().stream().filter("b"::equals).count();
        assertThat(moved).isEqualTo((int) onB);
        // roughly a third of keys lived on b
        assertThat(onB).isBetween(800L, 1200L);
    }

    @Test
    void keyAffinityRequiresAKey() {
        var lb = new IpHashBalancer(List.of(new Backend("a")));
        assertThatThrownBy(lb::pick).isInstanceOf(IllegalArgumentException.class);
    }
}
