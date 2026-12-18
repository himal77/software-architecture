package com.tradewind.ch01;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OrderAndMoneyTest {

    @Test
    void moneyAvoidsFloatingPointErrors() {
        Money sum = Money.of("0.10", "EUR").plus(Money.of("0.20", "EUR"));
        assertThat(sum).isEqualTo(Money.of("0.30", "EUR")); // 0.1 + 0.2 == 0.3 with BigDecimal
    }

    @Test
    void moneyRefusesToMixCurrencies() {
        assertThatThrownBy(() -> Money.of("1", "EUR").plus(Money.of("1", "USD")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void notionalIsPriceTimesQuantity() {
        Order o = new Order(UUID.randomUUID(), "acc-1", "BTC", Order.Side.BUY, 3,
                Money.of("40000.00", "EUR"), Instant.now());
        assertThat(o.notional()).isEqualTo(Money.of("120000.00", "EUR"));
    }

    @Test
    void invalidOrdersCannotBeConstructed() {
        assertThatThrownBy(() -> new Order(UUID.randomUUID(), "acc-1", "btc", Order.Side.BUY, 1,
                Money.of("1", "EUR"), Instant.now())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Order(UUID.randomUUID(), "acc-1", "BTC", Order.Side.BUY, 0,
                Money.of("1", "EUR"), Instant.now())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Order(UUID.randomUUID(), "acc-1", "BTC", Order.Side.BUY, 1,
                Money.of("0", "EUR"), Instant.now())).isInstanceOf(IllegalArgumentException.class);
    }
}
