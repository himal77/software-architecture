package com.tradewind.ch16;

import com.tradewind.ch12.CorrelationContext;
import com.tradewind.ch12.Histogram;
import com.tradewind.ch12.TraceContext;
import com.tradewind.ch15.MatchingEngine;
import com.tradewind.ch16.TradewindPlatform.OrderResult;
import com.tradewind.ch16.TradewindPlatform.OrderView;
import com.tradewind.ch16.TradewindPlatform.PlatformException;
import com.tradewind.ch16.TradewindPlatform.Reason;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/** End-to-end scenarios through the single facade: every assertion crosses at least three chapter boundaries. */
class PlatformScenarioTest {

    TestWorld w;

    @BeforeEach
    void setUp() {
        w = new TestWorld();
    }

    private Reason reasonOf(Runnable r) {
        try {
            r.run();
        } catch (PlatformException e) {
            return e.reason();
        }
        throw new AssertionError("expected a PlatformException");
    }

    @Test
    void happyPathTradeBetweenTwoUsers() {
        OrderResult sell = w.platform.submit(w.bearer("alice"), "a-1", w.sell("alice", 10, 10_000), null);
        assertThat(sell.status()).isEqualTo("RESTING");

        OrderResult buy = w.platform.submit(w.bearer("bob"), "b-1", w.buy("bob", 10, 10_050), null);
        assertThat(buy.status()).isEqualTo("FILLED");
        assertThat(buy.fills()).containsExactly(new TradewindPlatform.Fill(10_000, 10));   // maker's price, not bob's limit

        OrderView aliceView = w.platform.getOrder(w.bearer("alice"), sell.orderId(), null);
        assertThat(aliceView.status()).isEqualTo("FILLED");
        assertThat(aliceView.remaining()).isZero();
        assertThat(w.orders.storedOrders()).isEqualTo(2);
        assertThat(w.engine.delegate.liveBook("BTCEUR").restingOrders()).isZero();
    }

    @Test
    void retriedSubmissionWithSameKeyDoesNotDoubleFill() {
        w.platform.submit(w.bearer("alice"), "a-1", w.sell("alice", 10, 10_000), null);

        OrderResult first = w.platform.submit(w.bearer("bob"), "b-1", w.buy("bob", 10, 10_000), null);
        int engineCallsAfterFirst = w.engine.submitCalls.get();
        OrderResult retry = w.platform.submit(w.bearer("bob"), "b-1", w.buy("bob", 10, 10_000), null);

        assertThat(retry).isEqualTo(first);                                    // the ORIGINAL result, same trace id too
        assertThat(w.engine.submitCalls.get()).isEqualTo(engineCallsAfterFirst); // the engine was not called again
        assertThat(w.orders.storedOrders()).isEqualTo(2);

        // Proof there was no second fill: alice's 10 units are gone, so a NEW buy has nothing to match.
        OrderResult fresh = w.platform.submit(w.bearer("bob"), "b-2", w.buy("bob", 10, 10_000), null);
        assertThat(fresh.status()).isEqualTo("RESTING");
        assertThat(fresh.filledQuantity()).isZero();
    }

    @Test
    void reusingAKeyWithDifferentPayloadIsRejected() {
        w.platform.submit(w.bearer("bob"), "b-1", w.buy("bob", 10, 10_000), null);
        assertThat(reasonOf(() -> w.platform.submit(w.bearer("bob"), "b-1", w.buy("bob", 99, 10_000), null)))
                .isEqualTo(Reason.IDEMPOTENCY_CONFLICT);
    }

    @Test
    void idempotencyKeysAreScopedPerUser() {
        OrderResult a = w.platform.submit(w.bearer("alice"), "same-key", w.sell("alice", 1, 10_000), null);
        OrderResult b = w.platform.submit(w.bearer("bob"), "same-key", w.buy("bob", 1, 10_000), null);
        assertThat(b.orderId()).isNotEqualTo(a.orderId());
        assertThat(b.status()).isEqualTo("FILLED");   // bob did not receive alice's replayed result
    }

    @Test
    void userCannotReadOrCancelAnotherUsersOrder() {
        OrderResult alice = w.platform.submit(w.bearer("alice"), "a-1", w.sell("alice", 10, 10_000), null);

        assertThat(reasonOf(() -> w.platform.getOrder(w.bearer("bob"), alice.orderId(), null))).isEqualTo(Reason.FORBIDDEN);
        assertThat(reasonOf(() -> w.platform.cancel(w.bearer("bob"), alice.orderId(), null))).isEqualTo(Reason.FORBIDDEN);
        assertThat(w.engine.cancelCalls.get()).isZero();                        // rejected before touching the engine

        OrderView view = w.platform.getOrder(w.bearer("alice"), alice.orderId(), null);
        assertThat(view.status()).isEqualTo("RESTING");

        // Support staff may read (role) but a read-only support token still cannot cancel.
        assertThat(w.platform.getOrder(w.bearerWithRole("sue", "SUPPORT"), alice.orderId(), null).ownerId()).isEqualTo("alice");
        assertThat(reasonOf(() -> w.platform.cancel(w.bearerWithRole("sue", "SUPPORT"), alice.orderId(), null)))
                .isEqualTo(Reason.FORBIDDEN);

        assertThat(w.platform.cancel(w.bearer("alice"), alice.orderId(), null).status()).isEqualTo("CANCELLED");
    }

    @Test
    void userCannotPlaceOrdersOnSomeoneElsesAccount() {
        assertThat(reasonOf(() -> w.platform.submit(w.bearer("bob"), "k", w.buy("alice", 1, 10_000), null)))
                .isEqualTo(Reason.FORBIDDEN);
        assertThat(w.engine.submitCalls.get()).isZero();
    }

    @Test
    void unknownOrderIsNotFound() {
        assertThat(reasonOf(() -> w.platform.getOrder(w.bearer("alice"), UUID.randomUUID(), null))).isEqualTo(Reason.NOT_FOUND);
    }

    @Test
    void forgedAlgNoneTokenIsRejectedBeforeAnythingElseHappens() {
        assertThat(reasonOf(() -> w.platform.submit(TestWorld.forgedAlgNone("alice"), "a-1", w.sell("alice", 10, 10_000), null)))
                .isEqualTo(Reason.UNAUTHENTICATED);

        // No side effect anywhere behind the front door.
        assertThat(w.engine.submitCalls.get()).isZero();
        assertThat(w.idempotency.size()).isZero();
        assertThat(w.orders.storedOrders()).isZero();
        assertThat(w.counter("tradewind_rejections_total", "op", "submit", "reason", "UNAUTHENTICATED")).isEqualTo(1);

        // Same outcome for a missing header and for a tampered (but correctly shaped) token.
        assertThat(reasonOf(() -> w.platform.submit(null, "k", w.sell("alice", 1, 10_000), null))).isEqualTo(Reason.UNAUTHENTICATED);
        String good = w.bearer("alice");
        String tampered = good.substring(0, good.length() - 2) + (good.endsWith("AA") ? "BB" : "AA");
        assertThat(reasonOf(() -> w.platform.submit(tampered, "k", w.sell("alice", 1, 10_000), null))).isEqualTo(Reason.UNAUTHENTICATED);
        assertThat(w.engine.submitCalls.get()).isZero();
    }

    @Test
    void expiredTokenIsRejected() {
        String token = w.bearer("alice");
        w.clock.advance(Duration.ofMinutes(16));
        assertThat(reasonOf(() -> w.platform.submit(token, "k", w.sell("alice", 1, 10_000), null))).isEqualTo(Reason.UNAUTHENTICATED);
    }

    @Test
    void failingEngineOpensTheBreakerAndThePlatformAnswersDegradedInsteadOfHanging() {
        w.engine.failing = true;

        for (int i = 1; i <= 3; i++) {
            String key = "k-" + i;
            PlatformException e = org.junit.jupiter.api.Assertions.assertThrows(PlatformException.class,
                    () -> w.platform.submit(w.bearer("alice"), key, w.sell("alice", 1, 10_000), null));
            assertThat(e.reason()).isEqualTo(Reason.DEGRADED);
        }
        int callsWhileClosed = w.engine.submitCalls.get();
        assertThat(callsWhileClosed).isEqualTo(6);                              // 3 requests x 2 attempts
        assertThat(w.breaker.state()).isEqualTo(com.tradewind.ch03.CircuitBreaker.State.OPEN);

        // Breaker is open: fails fast, with a clear message, and does not call the engine at all.
        PlatformException open = assertTimeoutPreemptively(Duration.ofMillis(100), () ->
                org.junit.jupiter.api.Assertions.assertThrows(PlatformException.class,
                        () -> w.platform.submit(w.bearer("alice"), "k-4", w.sell("alice", 1, 10_000), null)));
        assertThat(open.reason()).isEqualTo(Reason.DEGRADED);
        assertThat(open.getMessage()).contains("unavailable").contains("circuit open");
        assertThat(open.traceId()).hasSize(32);
        assertThat(w.engine.submitCalls.get()).isEqualTo(callsWhileClosed);
        assertThat(w.counter("tradewind_rejections_total", "op", "submit", "reason", "DEGRADED")).isEqualTo(4);

        // Recovery: the dependency heals, the open window passes, a probe succeeds, and the SAME key now works.
        w.engine.failing = false;
        w.clock.advance(Duration.ofSeconds(31));
        OrderResult ok = w.platform.submit(w.bearer("alice"), "k-1", w.sell("alice", 1, 10_000), null);
        assertThat(ok.status()).isEqualTo("RESTING");
        assertThat(w.breaker.state()).isEqualTo(com.tradewind.ch03.CircuitBreaker.State.CLOSED);
        assertThat(w.engine.delegate.liveBook("BTCEUR").restingOrders()).isEqualTo(1);   // placed once, not once per attempt
    }

    @Test
    void metricsAndASharedTraceIdAreVisibleAfterwards() {
        String callerTrace = TraceContext.newRoot(new Random(5), true).format();
        String traceId = TraceContext.parse(callerTrace).orElseThrow().traceId();

        OrderResult sell = w.platform.submit(w.bearer("alice"), "a-1", w.sell("alice", 10, 10_000), callerTrace);
        w.platform.submit(w.bearer("bob"), "b-1", w.buy("bob", 10, 10_000), null);
        assertThatThrownBy(() -> w.platform.submit(TestWorld.forgedAlgNone("eve"), "e-1", w.buy("eve", 1, 1), null))
                .isInstanceOf(PlatformException.class);

        // metrics: request count, latency histogram, rejections
        assertThat(w.counter("tradewind_requests_total", "op", "submit", "outcome", "ok")).isEqualTo(2);
        assertThat(w.counter("tradewind_requests_total", "op", "submit", "outcome", "rejected")).isEqualTo(1);
        assertThat(w.counter("tradewind_rejections_total", "op", "submit", "reason", "UNAUTHENTICATED")).isEqualTo(1);
        Histogram latency = w.metrics.histogram("tradewind_request_duration_ms", "", Map.of("op", "submit"),
                1, 5, 10, 25, 50, 100, 250, 500, 1000);
        assertThat(latency.count()).isEqualTo(3);
        assertThat(latency.sum()).isPositive();

        // trace: the caller's trace id survives through the facade into the result, the spans and the engine call
        assertThat(sell.traceId()).isEqualTo(traceId);
        var callerSpans = w.platform.spans().stream().filter(s -> s.traceId().equals(traceId)).toList();
        assertThat(callerSpans).extracting(TradewindPlatform.SpanRecord::name).containsExactly("http.submit", "engine.submit");
        assertThat(callerSpans.get(1).parentSpanId()).isEqualTo(callerSpans.get(0).spanId());
        assertThat(w.engine.traceparents.get(0)).contains(traceId);
        assertThat(w.engine.traceparents.get(0)).contains(callerSpans.get(1).spanId());   // engine saw the child span
        assertThat(w.platform.spans().stream().map(TradewindPlatform.SpanRecord::traceId).distinct().count())
                .isEqualTo(3);                                                            // 3 requests = 3 distinct traces
        assertThat(CorrelationContext.current()).isEmpty();                               // no thread-local leak
    }

    @Test
    void engineBookCanBeRebuiltByReplayingItsInputLog() {
        w.platform.submit(w.bearer("alice"), "a-1", w.sell("alice", 10, 10_000), null);
        w.platform.submit(w.bearer("alice"), "a-2", w.sell("alice", 5, 10_100), null);
        w.platform.submit(w.bearer("bob"), "b-1", w.buy("bob", 12, 10_100), null);

        var live = w.engine.delegate.liveBook("BTCEUR");
        var rebuilt = MatchingEngine.replayBook("BTCEUR", w.engine.delegate.commandLog("BTCEUR"));
        assertThat(rebuilt.bestAsk()).isEqualTo(live.bestAsk());
        assertThat(rebuilt.restingQuantity()).isEqualTo(live.restingQuantity()).isEqualTo(3);
    }

    @Test
    void invalidRequestIsRejectedAsInvalidNotAsServerError() {
        assertThat(reasonOf(() -> w.platform.submit(w.bearer("alice"), "k", w.sell("alice", 0, 10_000), null)))
                .isEqualTo(Reason.INVALID_REQUEST);
        assertThat(reasonOf(() -> w.platform.submit(w.bearer("alice"), " ", w.sell("alice", 1, 10_000), null)))
                .isEqualTo(Reason.INVALID_REQUEST);
    }
}
