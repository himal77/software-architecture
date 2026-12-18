# Chapter 2 Project — Reliable Order Submission

**Platform feature:** reliable order submission. A trader's `POST /orders` can be retried, the service can crash
half-way through a trade, and the event bus can be down, yet no order is duplicated, no event is lost and no money
is left stuck.
**Concepts verified:** idempotency keys (exactly-once effect over at-least-once delivery), logical and vector clocks,
quorum arithmetic (CAP/consistency dial), the saga pattern with persisted state and compensation, the transactional
outbox with an at-least-once relay.

## What you build

| Class | Concept it proves |
|---|---|
| `IdempotencyStore` | Same key + same payload returns the stored result and runs once, even under concurrent retries; same key + different payload is rejected; failures release the key; entries expire. |
| `OrderSubmissionService` | The order row and its `OrderAccepted` event are written together, behind an idempotency key. |
| `LamportClock` | Logical time: a receive is always ordered after its send, with no wall clock involved. |
| `VectorClock` | `compare()` returns `BEFORE` / `AFTER` / `EQUAL` / `CONCURRENT`; concurrent writes are detected, not silently overwritten. |
| `Quorum` | `R + W > N` read/write overlap, failures tolerated, why Raft clusters use odd sizes. |
| `SagaStep`, `SagaState`, `SagaStateStore`, `SagaOrchestrator` | Orchestrated saga: persist after each step, compensate exactly the completed steps in reverse, resume after a crash. |
| `TradeSaga` | The Tradewind buy flow (reserve funds, place order, settle) over idempotent fake services. |
| `OutboxStore`, `OutboxRelay` | Publish-then-mark gives at-least-once delivery; a relay crash and restart loses nothing. |
| `DedupingConsumer` | An idempotent consumer turns at-least-once into an exactly-once effect. |
| `Money`, `Order` | Copied from chapter 1 so this module stands alone. |

## Run it

```bash
cd tradewind
mvn -f ch02-distributed-systems/pom.xml test
```

Expected: `Tests run: 28, Failures: 0` and `BUILD SUCCESS`. Plain JDK plus JUnit and AssertJ; no Docker, no network,
no sleeps (time is a test-controlled `Clock`, concurrency is coordinated with latches).

## Exercises (change the code, watch a test go red, then green)

1. **Cache the failure.** In `IdempotencyStore.execute`, delete the `entries.remove(key, candidate)` line in the
   `catch`. Which test fails? Explain in one sentence what a client would experience in production.
2. **Mark before you publish.** In `OutboxRelay.publishPending`, call `store.markPublished` *before*
   `publisher.publish`. Which test goes red and which delivery guarantee did you just downgrade to?
3. **Compensate in the wrong order.** In `SagaOrchestrator.compensate`, iterate the completed steps from the front
   instead of the back. Which assertion catches it? Then add a fourth step `notify` and decide whether it needs a
   real compensation or a retry-forever policy.
4. **Break resumability.** Remove the `store.save(...)` after `withCompleted`. Which test shows the orchestrator
   repeating `reserve-funds` after a crash, and why does the idempotent wallet still save the day?

## Where this connects later

Chapter 3 adds the retry and circuit-breaker layer that makes these idempotent calls safe to repeat. Chapters on
databases and messaging replace the in-memory outbox and saga log with Postgres tables and Kafka, and the capstone
(Chapter 16) wires this submission path in front of the matching engine.
