package com.tradewind.ch04;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tradewind.ch04.Fixtures.Env;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.tradewind.ch04.Fixtures.buy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CloudEventTest {

    private static final String TIME = "2026-01-15T10:00:00Z";

    @Test
    void placingAnOrderPublishesAFatCloudEvent() throws Exception {
        Env env = new Env();
        env.service.place("alice", "k1", buy("BTC/EUR", 2, "60000"));

        CloudEvent e = env.events.get(0);
        JsonNode json = new ObjectMapper().valueToTree(e);

        assertThat(json.get("specversion").asText()).isEqualTo("1.0");
        assertThat(json.get("type").asText()).isEqualTo("com.tradewind.order.placed");
        assertThat(json.get("id").asText()).isEqualTo("evt-1");
        // event-carried state transfer: consumers need no call back to the order service
        assertThat(json.get("data").get("symbol").asText()).isEqualTo("BTC/EUR");
        assertThat(json.get("data").get("quantity").asLong()).isEqualTo(2);
    }

    @Test
    void envelopeRejectsMissingIdNonReverseDnsTypeAndBadTimestamp() {
        assertThatThrownBy(() -> new CloudEvent("1.0", " ", "/svc", "com.tradewind.x.y", TIME, null, Map.of()))
                .hasMessageContaining("id");
        assertThatThrownBy(() -> new CloudEvent("1.0", "1", "/svc", "OrderPlaced", TIME, null, Map.of()))
                .hasMessageContaining("reverse-DNS");
        assertThatThrownBy(() -> new CloudEvent("1.0", "1", "/svc", "com.tradewind.x.y", "yesterday", null, Map.of()))
                .isInstanceOf(java.time.format.DateTimeParseException.class);
        assertThatThrownBy(() -> new CloudEvent("0.3", "1", "/svc", "com.tradewind.x.y", TIME, null, Map.of()))
                .hasMessageContaining("specversion");
    }

    @Test
    void duplicateDeliveryIsProcessedOnceByAnIdempotentConsumer() {
        List<CloudEvent> processed = new ArrayList<>();
        var consumer = new DedupingConsumer(processed::add);
        CloudEvent e = new CloudEvent("1.0", "evt-9", "/svc/a", "com.tradewind.order.placed", TIME, null, Map.of());

        consumer.accept(e);
        consumer.accept(e); // broker redelivery (at-least-once)
        // Same id from a DIFFERENT source is a different event: id is only unique per source.
        consumer.accept(new CloudEvent("1.0", "evt-9", "/svc/b", "com.tradewind.order.placed", TIME, null, Map.of()));

        assertThat(processed).hasSize(2);
    }

    @Test
    void replayedHttpRequestDoesNotPublishASecondEvent() {
        Env env = new Env();
        env.service.place("alice", "k1", buy("BTC/EUR", 2, "60000"));
        env.service.place("alice", "k1", buy("BTC/EUR", 2, "60000"));
        assertThat(env.events).hasSize(1);
    }
}
