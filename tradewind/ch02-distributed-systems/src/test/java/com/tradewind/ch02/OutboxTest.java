package com.tradewind.ch02;

import com.tradewind.ch02.OutboxStore.OutboxEvent;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OutboxTest {

    private final OutboxStore store = new OutboxStore();

    private void seed(int n) {
        for (int i = 1; i <= n; i++) store.append("e" + i, "OrderAccepted", "payload-" + i);
    }

    @Test
    void relayPublishesInOrderAndMarksPublished() {
        seed(3);
        List<String> broker = new ArrayList<>();

        int published = new OutboxRelay(store, e -> broker.add(e.id())).publishPending();

        assertThat(published).isEqualTo(3);
        assertThat(broker).containsExactly("e1", "e2", "e3");
        assertThat(store.pending()).isEmpty();
    }

    @Test
    void brokerOutageLeavesEventsPendingAndNothingIsLost() {
        seed(3);
        OutboxRelay down = new OutboxRelay(store, e -> { throw new IllegalStateException("broker down"); });

        assertThatThrownBy(down::publishPending).isInstanceOf(IllegalStateException.class);

        assertThat(store.pending()).extracting(OutboxEvent::id).containsExactly("e1", "e2", "e3");
    }

    @Test
    void relayCrashThenRestartDeliversEverythingAtLeastOnce() {
        seed(4);
        List<String> broker = new ArrayList<>();

        // Crash on e3: the broker accepted e3 but the relay died before it could mark it published.
        OutboxRelay crashing = new OutboxRelay(store, e -> {
            broker.add(e.id());
            if (e.id().equals("e3")) throw new IllegalStateException("relay process killed");
        });
        assertThatThrownBy(crashing::publishPending).isInstanceOf(IllegalStateException.class);

        // Restart: a brand new relay instance, same outbox table.
        new OutboxRelay(store, e -> broker.add(e.id())).publishPending();

        assertThat(broker).containsAll(List.of("e1", "e2", "e3", "e4"));   // nothing lost
        assertThat(broker).containsExactly("e1", "e2", "e3", "e3", "e4");  // e3 duplicated: at-least-once
        assertThat(store.pending()).isEmpty();
    }

    @Test
    void idempotentConsumerTurnsAtLeastOnceIntoExactlyOnceEffect() {
        seed(4);
        DedupingConsumer consumer = new DedupingConsumer();
        OutboxRelay crashing = new OutboxRelay(store, e -> {
            consumer.accept(e);
            if (e.id().equals("e2")) throw new IllegalStateException("crash after publish, before ack");
        });
        assertThatThrownBy(crashing::publishPending).isInstanceOf(IllegalStateException.class);
        new OutboxRelay(store, consumer::accept).publishPending();

        assertThat(consumer.processed()).extracting(OutboxEvent::id).containsExactly("e1", "e2", "e3", "e4");
    }

    @Test
    void orderAndEventAreWrittenTogetherByTheService() {
        var svc = new OrderSubmissionService(
                new IdempotencyStore(java.time.Clock.systemUTC(), java.time.Duration.ofHours(1)), store);
        var order = new Order(java.util.UUID.randomUUID(), "acc", "ETH", Order.Side.SELL, 2,
                Money.of("3000", "EUR"), java.time.Instant.now());

        svc.submit("k", order);

        assertThat(svc.storedOrders()).isEqualTo(1);
        assertThat(store.pending()).hasSize(1);
        assertThat(store.pending().get(0).type()).isEqualTo("OrderAccepted");
    }
}
