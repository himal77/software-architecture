package com.tradewind.ch12;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SloTest {
    private final SloCalculator slo = new SloCalculator(0.999);
    private static final Duration THIRTY_DAYS = Duration.ofDays(30);

    @Test
    void ninetyNineNineBudgetIs43Minutes12SecondsPerMonth() {
        assertThat(slo.errorBudget()).isCloseTo(0.001, within(1e-12));
        assertThat(slo.allowedDowntime(THIRTY_DAYS)).isEqualTo(Duration.ofMinutes(43).plusSeconds(12));
    }

    @Test
    void sliAndBudgetRemaining() {
        // 10,000,000 requests, 4,000 failed: allowed 10,000 bad, so 60% of the budget remains
        assertThat(slo.sli(9_996_000, 10_000_000)).isCloseTo(0.9996, within(1e-9));
        assertThat(slo.budgetRemaining(9_996_000, 10_000_000)).isCloseTo(0.6, within(1e-9));
        assertThat(slo.budgetRemaining(9_980_000, 10_000_000)).isLessThan(0); // 20,000 bad: SLO violated
        assertThat(slo.budgetRemaining(0, 0)).isEqualTo(1.0);
    }

    @Test
    void sreWorkbookBurnRateExamples() {
        // Error ratio of 0.1% against a 0.1% budget is burn rate 1: budget lasts exactly the 30 days.
        assertThat(slo.burnRate(0.001)).isCloseTo(1.0, within(1e-9));
        // 1.44% errors is burn 14.4; sustained 1h it spends 2% of the monthly budget.
        assertThat(slo.burnRate(0.0144)).isCloseTo(14.4, within(1e-9));
        assertThat(SloCalculator.budgetConsumed(14.4, Duration.ofHours(1), THIRTY_DAYS)).isCloseTo(0.02, within(1e-9));
        // Burn 6 for 6h = 5%; burn 1 for 3 days = 10%.
        assertThat(SloCalculator.budgetConsumed(6, Duration.ofHours(6), THIRTY_DAYS)).isCloseTo(0.05, within(1e-9));
        assertThat(SloCalculator.budgetConsumed(1, Duration.ofDays(3), THIRTY_DAYS)).isCloseTo(0.10, within(1e-9));
    }

    @Test
    void fastBurnPagesOnlyWhenBothWindowsAgree() {
        var alert = new BurnRateAlert(slo, BurnRateAlert.DEFAULT_RULES);
        // Ongoing outage: 2% errors in every window
        assertThat(alert.firing(w -> 0.02)).extracting(BurnRateAlert.Rule::severity)
                .contains(BurnRateAlert.Severity.PAGE);
        // Recovered: the 1h window still remembers the incident but the last 5 minutes are clean -> no page
        Map<Duration, Double> recovered = Map.of(
                Duration.ofHours(1), 0.02, Duration.ofMinutes(5), 0.0,
                Duration.ofHours(6), 0.004, Duration.ofMinutes(30), 0.0,
                Duration.ofDays(3), 0.0005);
        assertThat(alert.firing(recovered::get)).isEmpty();
    }

    @Test
    void slowBurnOpensTicketButDoesNotPage() {
        var alert = new BurnRateAlert(slo, BurnRateAlert.DEFAULT_RULES);
        // 0.15% errors: burn 1.5, above the ticket threshold of 1 but well below 6 and 14.4
        List<BurnRateAlert.Rule> fired = alert.firing(w -> 0.0015);
        assertThat(fired).hasSize(1);
        assertThat(fired.get(0).severity()).isEqualTo(BurnRateAlert.Severity.TICKET);
    }

    @Test
    void healthyServiceFiresNothing() {
        assertThat(new BurnRateAlert(slo, BurnRateAlert.DEFAULT_RULES).firing(w -> 0.0005)).isEmpty();
    }

    @Test
    void objectiveMustBeAProperFraction() {
        assertThatThrownBy(() -> new SloCalculator(1.0)).isInstanceOf(IllegalArgumentException.class);
    }
}
