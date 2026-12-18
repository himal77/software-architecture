package com.tradewind.ch10;

import static com.tradewind.ch10.Fixture.bd;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class WalletAggregateTest {

    @Test
    void replayingTheEventsEqualsTheLiveState() {
        var f = new Fixture(1000);
        f.service.open("w1", "EUR");
        f.service.deposit("w1", bd("100"), "BANK");
        f.service.withdraw("w1", bd("30"));
        var live = f.service.settleTrade("w1", "t1", bd("-20"));

        var replayed = Wallet.replay(Wallet.empty("w1"), f.store.read("w1", 0));

        assertThat(replayed).isEqualTo(live);
        assertThat(replayed.balance()).isEqualByComparingTo("50");
        assertThat(replayed.version()).isEqualTo(4);
    }

    @Test
    void withdrawalBeyondBalanceIsRejectedAndEmitsNothing() {
        var f = new Fixture(1000);
        f.service.open("w1", "EUR");
        f.service.deposit("w1", bd("10"), "BANK");

        assertThatThrownBy(() -> f.service.withdraw("w1", bd("10.01")))
                .isInstanceOf(InsufficientFundsException.class);

        // a rejected command leaves no trace in the log: only facts are stored
        assertThat(f.store.currentVersion("w1")).isEqualTo(2);
    }

    @Test
    void aTradeSettlementCannotDriveTheBalanceNegative() {
        var f = new Fixture(1000);
        f.service.open("w1", "EUR");
        f.service.deposit("w1", bd("5"), "BANK");

        assertThatThrownBy(() -> f.service.settleTrade("w1", "t1", bd("-6")))
                .isInstanceOf(InsufficientFundsException.class);
    }

    @Test
    void settlingTheSameTradeTwiceIsIdempotent() {
        var f = new Fixture(1000);
        f.service.open("w1", "EUR");
        f.service.deposit("w1", bd("100"), "BANK");
        f.service.settleTrade("w1", "t1", bd("-40"));
        f.service.settleTrade("w1", "t1", bd("-40")); // redelivered command

        assertThat(f.service.current("w1").balance()).isEqualByComparingTo("60");
        assertThat(f.store.currentVersion("w1")).isEqualTo(3);
    }

    @Test
    void commandsOnAnUnopenedWalletAreRefused() {
        var f = new Fixture(1000);
        assertThatThrownBy(() -> f.service.deposit("ghost", bd("1"), "BANK"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void nonPositiveAmountsAreRefused() {
        var f = new Fixture(1000);
        f.service.open("w1", "EUR");
        assertThatThrownBy(() -> f.service.deposit("w1", bd("0"), "BANK"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
