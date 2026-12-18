package com.tradewind.ch11;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ChaosTest {

    private record Run(ResilientOrderService service, FailureInjector chaos, RetryBudget budget, List<Duration> delays) {}

    private Run run(long seed, double failureProbability, int orders) {
        var delays = new ArrayList<Duration>();
        var chaos = new FailureInjector(seed, failureProbability, 0.2, Duration.ofMillis(500), delays::add);
        var budget = new RetryBudget(0.2, 10);
        var service = new ResilientOrderService(id -> chaos.call(() -> true), budget, 3);
        for (int i = 0; i < orders; i++) service.submit("order-" + i);
        return new Run(service, chaos, budget, delays);
    }

    @Test
    void noAcceptedOrderIsLostAndEveryOrderEndsFilledOrRejected() {
        var r = run(42, 0.3, 200);

        // the SLO-style invariant, checked over the whole run
        assertThat(r.service().orders()).hasSize(200);
        assertThat(r.service().orders().values())
                .allMatch(s -> s == ResilientOrderService.Status.FILLED || s == ResilientOrderService.Status.REJECTED);
        // sanity: chaos really happened and the platform really absorbed some of it
        assertThat(r.chaos().injectedFailures()).isGreaterThan(20);
        assertThat(r.delays()).isNotEmpty();
        assertThat(r.service().orders().values()).contains(ResilientOrderService.Status.FILLED);
    }

    @Test
    void theInvariantHoldsEvenWhenTheDependencyIsCompletelyDown() {
        var r = run(7, 1.0, 100);

        assertThat(r.service().orders().values()).containsOnly(ResilientOrderService.Status.REJECTED);
        assertThat(r.service().orders()).hasSize(100);
        // and the outage was not hammered: calls stay near requests + 20% budget, not 3x
        assertThat(r.chaos().calls()).isLessThanOrEqualTo(100 + 20 + 1);
    }

    @Test
    void theSameSeedReplaysTheSameChaos() {
        Map<String, ResilientOrderService.Status> first = run(99, 0.4, 100).service().orders();
        Map<String, ResilientOrderService.Status> second = run(99, 0.4, 100).service().orders();

        assertThat(second).isEqualTo(first);
    }

    @Test
    void injectorWithZeroProbabilitiesIsTransparent() {
        var chaos = new FailureInjector(1, 0, 0, Duration.ZERO, d -> { });

        assertThat(chaos.call(() -> "ok")).isEqualTo("ok");
        assertThat(chaos.injectedFailures()).isZero();
    }
}
