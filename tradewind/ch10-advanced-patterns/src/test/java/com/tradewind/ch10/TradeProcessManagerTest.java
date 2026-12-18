package com.tradewind.ch10;

import static com.tradewind.ch10.Fixture.bd;
import static com.tradewind.ch10.TradeProcessManager.Step.*;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TradeProcessManagerTest {

    @Test
    void happyPathDepositsTradesAndSettles() {
        var f = new Fixture(1000);
        f.service.open("w1", "EUR");
        var pm = new TradeProcessManager(f.service, id -> true);

        pm.start("p1", "w1", bd("100"), bd("60"));
        while (pm.advance("p1")) { /* run to completion */ }

        assertThat(pm.historyOf("p1")).containsExactly(STARTED, DEPOSITED, TRADE_EXECUTED, SETTLED);
        assertThat(f.service.current("w1").balance()).isEqualByComparingTo("40");
    }

    @Test
    void rejectedTradeCompensatesTheDeposit() {
        var f = new Fixture(1000);
        f.service.open("w1", "EUR");
        var pm = new TradeProcessManager(f.service, id -> false);

        pm.start("p1", "w1", bd("100"), bd("60"));
        while (pm.advance("p1")) { }

        assertThat(pm.stepOf("p1")).isEqualTo(COMPENSATED);
        assertThat(f.service.current("w1").balance()).isEqualByComparingTo("0");
        // history keeps both the deposit and its compensation: nothing is erased
        assertThat(f.store.currentVersion("w1")).isEqualTo(3);
    }

    @Test
    void aFinishedProcessIgnoresFurtherAdvances() {
        var f = new Fixture(1000);
        f.service.open("w1", "EUR");
        var pm = new TradeProcessManager(f.service, id -> true);
        pm.start("p1", "w1", bd("100"), bd("60"));
        while (pm.advance("p1")) { }
        long version = f.store.currentVersion("w1");

        assertThat(pm.advance("p1")).isFalse();
        assertThat(f.store.currentVersion("w1")).isEqualTo(version);
    }

    @Test
    void aRetriedSettlementStepDoesNotChargeTwice() {
        var f = new Fixture(1000);
        f.service.open("w1", "EUR");
        f.service.deposit("w1", bd("100"), "BANK");

        // simulate: the settle command succeeded, the process crashed before saving its new state, retry
        f.service.settleTrade("w1", "p1", bd("-60"));
        f.service.settleTrade("w1", "p1", bd("-60"));

        assertThat(f.service.current("w1").balance()).isEqualByComparingTo("40");
    }
}
