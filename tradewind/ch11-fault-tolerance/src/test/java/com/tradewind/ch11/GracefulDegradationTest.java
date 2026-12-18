package com.tradewind.ch11;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

class GracefulDegradationTest {

    private final MutableClock clock = new MutableClock();
    private final AtomicBoolean feedDown = new AtomicBoolean(false);
    private final GracefulDegradation service = new GracefulDegradation(clock, symbol -> {
        if (feedDown.get()) throw new java.io.IOException("market data feed down");
        return new BigDecimal("64000.50");
    }, Duration.ofMinutes(5));

    @Test
    void healthyFeedGivesFreshQuotes() {
        var q = service.quote("BTC-EUR");

        assertThat(q.stale()).isFalse();
        assertThat(q.price()).isEqualByComparingTo("64000.50");
    }

    @Test
    void feedOutageFallsBackToTheCachedQuoteMarkedStale() {
        service.quote("BTC-EUR");
        feedDown.set(true);
        clock.advance(Duration.ofMinutes(2));

        var q = service.quote("BTC-EUR");

        assertThat(q.stale()).isTrue();
        assertThat(q.price()).isEqualByComparingTo("64000.50");
    }

    @Test
    void aTooOldCachedQuoteIsNotServed() {
        service.quote("BTC-EUR");
        feedDown.set(true);
        clock.advance(Duration.ofMinutes(6));

        assertThatThrownBy(() -> service.quote("BTC-EUR"))
                .isInstanceOf(GracefulDegradation.ServiceUnavailableException.class);
    }

    @Test
    void neverSeenSymbolDuringOutageIsUnavailable() {
        feedDown.set(true);

        assertThatThrownBy(() -> service.quote("ETH-EUR"))
                .isInstanceOf(GracefulDegradation.ServiceUnavailableException.class);
    }

    @Test
    void readOnlyModeStopsWritesButReadsKeepWorking() {
        service.setReadOnly(true);

        assertThatThrownBy(service::requireWritable).isInstanceOf(GracefulDegradation.ReadOnlyModeException.class);
        assertThat(service.quote("BTC-EUR").price()).isNotNull();

        service.setReadOnly(false);
        service.requireWritable(); // no exception
    }
}
