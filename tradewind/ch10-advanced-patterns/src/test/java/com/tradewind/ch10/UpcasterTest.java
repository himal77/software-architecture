package com.tradewind.ch10;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class UpcasterTest {

    // exactly what the first release of Tradewind wrote to disk: key "amt", no "source"
    private static final RawEvent V1_DEPOSIT =
            new RawEvent("Deposited", 1, Map.of("walletId", "w1", "amt", "40.00"));

    @Test
    void oldV1EventsStillLoadAsCurrentEvents() {
        var store = new EventStore(EventCodec.standard());
        store.appendRaw("w1", 0, List.of(new RawEvent("Opened", 1, Map.of("walletId", "w1", "currency", "EUR")), V1_DEPOSIT));

        var events = store.read("w1", 0);

        assertThat(events.get(1).event())
                .isEqualTo(new WalletEvent.Deposited("w1", new BigDecimal("40.00"), "UNKNOWN"));
    }

    @Test
    void mixedV1AndV2HistoryReplaysToTheRightBalance() {
        var f = new Fixture(1000);
        f.store.appendRaw("w1", 0, List.of(new RawEvent("Opened", 1, Map.of("walletId", "w1", "currency", "EUR")), V1_DEPOSIT));

        f.service.deposit("w1", new BigDecimal("10"), "CARD"); // written as v2

        assertThat(f.service.current("w1").balance()).isEqualByComparingTo("50");
    }

    @Test
    void upcastingDoesNotRewriteTheStoredEvent() {
        var original = V1_DEPOSIT;
        var upcast = EventUpcaster.standard().upcast(original);

        assertThat(upcast.schemaVersion()).isEqualTo(2);
        assertThat(original.schemaVersion()).isEqualTo(1);
        assertThat(original.data()).containsKey("amt");
    }

    @Test
    void stepsChainSoAV1EventCanReachV3() {
        var upcaster = EventUpcaster.standard()
                .register("Deposited", 2, d -> { d.put("channel", "WEB"); return d; });

        var out = upcaster.upcast(V1_DEPOSIT);

        assertThat(out.schemaVersion()).isEqualTo(3);
        assertThat(out.data()).containsEntry("source", "UNKNOWN").containsEntry("channel", "WEB");
    }

    @Test
    void currentVersionEventsPassThroughUntouched() {
        var codec = EventCodec.standard();
        var e = new WalletEvent.Withdrawn("w1", new BigDecimal("3"));

        assertThat(codec.decode(codec.encode(e))).isEqualTo(e);
    }

    @Test
    void unknownEventTypesFailLoudly() {
        var codec = EventCodec.standard();
        assertThatThrownBy(() -> codec.decode(new RawEvent("Mystery", 1, Map.of())))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
