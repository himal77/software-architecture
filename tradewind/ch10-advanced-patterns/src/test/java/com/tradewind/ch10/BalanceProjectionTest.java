package com.tradewind.ch10;

import static com.tradewind.ch10.Fixture.bd;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import org.junit.jupiter.api.Test;

class BalanceProjectionTest {

    @Test
    void projectionFollowsTheStoreThroughSubscription() {
        var f = new Fixture(1000);
        var projection = new BalanceProjection();
        f.store.subscribe(projection::handle);

        f.service.open("w1", "EUR");
        f.service.deposit("w1", bd("100"), "BANK");
        f.service.withdraw("w1", bd("25"));

        assertThat(projection.balanceOf("w1")).isEqualByComparingTo("75");
        assertThat(projection.balanceOf("w1")).isEqualByComparingTo(f.service.current("w1").balance());
    }

    @Test
    void duplicateDeliveryDoesNotDoubleCount() {
        var f = new Fixture(1000);
        var delivered = new ArrayList<StoredEvent>();
        f.store.subscribe(delivered::add);
        f.service.open("w1", "EUR");
        f.service.deposit("w1", bd("100"), "BANK");

        var projection = new BalanceProjection();
        delivered.forEach(projection::handle);
        delivered.forEach(projection::handle); // at-least-once broker redelivers everything

        assertThat(projection.balanceOf("w1")).isEqualByComparingTo("100");
    }

    @Test
    void rebuildFromScratchGivesTheSameBalances() {
        var f = new Fixture(1000);
        var live = new BalanceProjection();
        f.store.subscribe(live::handle);
        f.service.open("a", "EUR");
        f.service.open("b", "EUR");
        f.service.deposit("a", bd("10"), "BANK");
        f.service.deposit("b", bd("20"), "BANK");
        f.service.settleTrade("b", "t1", bd("-5"));

        var rebuilt = new BalanceProjection();
        rebuilt.rebuild(f.store);

        assertThat(rebuilt.balanceOf("a")).isEqualByComparingTo(live.balanceOf("a"));
        assertThat(rebuilt.balanceOf("b")).isEqualByComparingTo("15");
    }

    @Test
    void rebuildingAnAlreadyPopulatedProjectionDoesNotDoubleCount() {
        var f = new Fixture(1000);
        var projection = new BalanceProjection();
        f.store.subscribe(projection::handle);
        f.service.open("a", "EUR");
        f.service.deposit("a", bd("10"), "BANK");

        projection.rebuild(f.store);

        assertThat(projection.balanceOf("a")).isEqualByComparingTo("10");
    }

    @Test
    void aMissedEventIsDetectedInsteadOfSilentlyCorrupting() {
        var projection = new BalanceProjection();
        projection.handle(new StoredEvent("w1", 1, new WalletEvent.Opened("w1", "EUR")));

        assertThatThrownBy(() -> projection.handle(
                new StoredEvent("w1", 3, new WalletEvent.Deposited("w1", bd("5"), "BANK"))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("gap");
    }

    @Test
    void readModelMayBeStaleUntilItCatchesUp() {
        var f = new Fixture(1000);
        var projection = new BalanceProjection(); // deliberately NOT subscribed yet
        f.service.open("a", "EUR");
        f.service.deposit("a", bd("10"), "BANK");

        assertThat(projection.balanceOf("a")).isEqualByComparingTo("0"); // eventual consistency
        projection.rebuild(f.store);
        assertThat(projection.balanceOf("a")).isEqualByComparingTo("10");
    }
}
