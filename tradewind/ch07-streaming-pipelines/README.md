# Chapter 7 Project — The Trade-Event Pipeline and Live Candles

**Platform feature:** every executed trade becomes an event; a pipeline turns the event stream into per-minute
OHLC candles for the live charts. There is no real Kafka here: the module is a faithful in-memory model of the
parts that matter, so you can test the *behaviour* (ordering, redelivery, lateness) deterministically.
**Concepts verified:** logs and partitions, per-key ordering, consumer groups and offsets, rebalancing, at-least-once
delivery, idempotent consumers, event time vs processing time, watermarks and allowed lateness, back-pressure,
dead-letter queues.

## What you build

| Class | Concept it proves |
|---|---|
| `TradeEvent`, `LogRecord`, `Candle` | Event carries its own event time and unique id; a record is addressed by (partition, offset). |
| `PartitionedLog` | Append-only partitions; key hash picks the partition, so same key = same partition = same order; reading does not consume. |
| `ConsumerGroup` | One owner per partition, committed offsets, rebalance on leave/crash, crash before commit means redelivery (at-least-once), lag. |
| `IdempotentConsumer` | Dedupe by event id turns at-least-once delivery into an exactly-once *effect*. |
| `TumblingWindowAggregator` | OHLC candles by event time, watermark, allowed lateness with corrections, side output for too-late events, bounded state. |
| `BoundedQueue` | Back-pressure: producer blocks (`put`) or is rejected (`offer`) when the consumer cannot keep up. |
| `DeadLetterQueue`, `RetryingProcessor` | Poison messages are retried N times then parked, so one bad record cannot block the partition. |

## Run it

```bash
cd tradewind
mvn -f ch07-streaming-pipelines/pom.xml test
```

Expected: `Tests run: 35, Failures: 0` and `BUILD SUCCESS`. Plain JDK, no broker, no network. The one concurrency
test (`BoundedQueueTest.putBlocksProducerUntilConsumerMakesRoom`) waits on the producer thread's observable state
rather than sleeping.

## Exercises (change the code, watch a test go red, then green)

1. **Break the key.** In `PartitionedLog.append`, pick the partition with a round-robin counter instead of
   `partitionFor(key)`. Which tests fail? What would that do to the candle for a symbol in production?
2. **Forget the rewind.** In `ConsumerGroup.rebalance`, delete `position.clear()`. `crashBeforeCommitCausesRedelivery`
   goes red. Explain what the new owner would have silently skipped, and why that is *data loss*.
3. **Zero lateness.** Construct the aggregator with `allowedLateness = Duration.ZERO` in
   `lateEventWithinAllowedLatenessCorrectsTheCandle`. Where does the 25-second-late trade go now? Is that acceptable
   for a chart? For a regulatory report?
4. **Process-then-remember.** In `IdempotentConsumer.handle`, move `processed.add(id)` before the effect. Which test
   fails, and what real failure does it model?
5. **Extend.** Add a sliding (hopping) window variant, or make `ConsumerGroup` sticky so a rebalance moves as few
   partitions as possible, and write the tests first.

## Where this connects later

Chapter 9 (partitioning) goes deeper on choosing partition keys and hot partitions. Chapter 10 (advanced patterns)
covers sagas and the outbox, which rely on the same idempotency idea and are how services reliably publish the
`TradeEvent`s consumed here. Chapter 12 (observability) alerts on consumer lag, as modelled by
`ConsumerGroup.lag()`. The capstone (Chapter 16) feeds the candles into the chart API and the quote cache of Chapter 6.
