# Chapter 7 — Worked Examples

Everything here exists, with tests, in the chapter project (`tradewind/ch07-streaming-pipelines`). The module is an
in-memory model of Kafka's behaviour, not Kafka itself, so each example shows a *rule* you can then recognise in the
real system.

## Example 1 — Partition by key: order only where it matters

```java
public int partitionFor(String key) {
    return Math.floorMod(key.hashCode(), partitions.size());   // floorMod: hashCode may be negative
}

for (int i = 0; i < 100; i++) log.append("BTC-EUR", "e" + i);   // always the same partition, offsets 0..99 in order
```

A single log cannot be written or read by many machines, so a topic is split into partitions. Order is guaranteed
**only within a partition**. Using the symbol (or account id) as the key sends every event of that entity to one
partition, which gives exactly the ordering a candle or a balance needs, while different symbols proceed in parallel.

**Lesson:** the partition key is the most important design decision of a streaming system. It fixes your ordering
guarantee, your maximum parallelism (partitions per consumer group) and your hot-spot risk (one very busy symbol means
one overloaded partition). Changing the partition count later remaps keys, so choose generously up front.

## Example 2 — Consumer groups, offsets and the crash-before-commit window

```java
group.join("A");
List<LogRecord<Integer>> first = group.poll("A", 10);   // processed, but never committed
group.crash("A");

group.join("B");
List<LogRecord<Integer>> second = group.poll("B", 10);  // second equals first: redelivered
```

Committed offsets belong to the *group*, so the new owner resumes from the last commit. If the old member died after
doing the work but before committing, those records come again. That is **at-least-once**. The opposite order
(commit first, then process) gives **at-most-once**: a crash in between loses the record forever.

| Order of operations | Crash in the gap causes | Semantics |
|---|---|---|
| process, then commit | duplicate processing | at-least-once |
| commit, then process | lost record | at-most-once |
| process + commit atomically (transaction, or idempotent effect) | neither | effectively exactly-once |

**Lesson:** for money you choose at-least-once (a duplicate can be detected, a loss cannot) and fix the duplicates in
the consumer. Consumer lag (`end offset - committed offset`, `ConsumerGroup.lag()`) is the first number to alert on.

## Example 3 — Rebalancing: one owner per partition, always

```java
group.join("A"); group.join("B"); group.join("C");   // 6 partitions -> 2 each
group.leave("B");                                      // rebalance: A and C cover all 6, nobody owns one twice
```

```java
for (int p = 0; p < log.partitionCount(); p++)
    assignment.get(sorted.get(p % sorted.size())).add(p);   // exactly one owner per partition
position.clear();                                           // new owners restart from the last COMMIT
```

Two members reading the same partition would process events twice and out of order; an unowned partition would stall.
The rebalance recomputes ownership and rewinds every read position to the committed offset. A group with more members
than partitions leaves the extras idle, so **partition count caps parallelism**. Real Kafka also pauses consumption
during a rebalance, which is why frequent rebalances (flapping pods, long processing exceeding the poll timeout) hurt.

**Lesson:** scale consumers by adding partitions first, members second, and size processing time per batch so that
members are not kicked out of the group for being slow.

## Example 4 — Idempotent consumer: exactly-once *effect* from at-least-once delivery

```java
public synchronized boolean handle(V value) {
    String id = idOf.apply(value);
    if (processed.contains(id)) { duplicatesSkipped++; return false; }
    effect.accept(value);
    processed.add(id);          // remembered only after the effect succeeded
    return true;
}
```

The pipeline test crashes a worker before its commit, lets a second worker re-read the whole batch, and still ends with a
candle volume of exactly 2 + 3 + 5 = 10, because the four redelivered trades are recognised by `eventId`.

**Lesson:** "exactly-once delivery" is not achievable over a network that can lose acknowledgements; what exists is
at-least-once delivery plus an idempotent effect (a dedupe table, a unique constraint, or Kafka's idempotent producer
and transactions inside Kafka-to-Kafka flows). In a real service, the dedupe record and the business change must be
written in the **same database transaction**, otherwise a crash between them re-opens the duplicate window.

## Example 5 — Event time, watermarks and allowed lateness

```java
// 1-minute windows, tolerate 10 s of disorder, keep state 30 s after firing
new TumblingWindowAggregator(Duration.ofMinutes(1), Duration.ofSeconds(10), Duration.ofSeconds(30));
```

Timeline for the 00:00 candle (arrival order, event time in brackets):

| Arrives | Event time | Watermark afterwards | What happens |
|---|---|---|---|
| trade @100 | 00:00:50 | 00:00:40 | goes into the 00:00 window |
| trade @90 | 00:00:10 | 00:00:40 | out of order, still the 00:00 window; it becomes the **open** price |
| trade @95 | 00:01:05 | 00:00:55 | goes into the 00:01 window; 00:00 not closed yet |
| trade @96 | 00:01:15 | 00:01:05 | watermark passes 00:01:00: **00:00 candle fires** |
| trade @120 | 00:00:40 | 00:01:05 | 25 s late but within the 30 s grace: **corrected candle** re-emitted |
| (later) trade | 00:00:20 | after 00:01:30 | beyond the grace period: **side output**, never silently dropped |

The watermark is the highest event time seen minus the tolerated disorder, i.e. a *claim* that nothing older is still
expected. Processing time would put each trade in the minute it arrived in, so the candle would change with network
jitter and would differ if you replayed the same log tomorrow. Event time gives the same answer every run.

**Lesson:** every streaming job needs three explicit policies: how long to wait for stragglers (out-of-orderness), how long
to keep correcting results (allowed lateness) and where to send what is too late (side output or DLQ). Larger waits mean
more accurate but later results and more state in memory; that is the latency/completeness trade-off of stream processing.

## Example 6 — Back-pressure and dead-letter queues: surviving slow and bad consumers

```java
var q = new BoundedQueue<Integer>(2);
q.offer(1); q.offer(2);
q.offer(3);                  // false: full, so the caller must shed load (e.g. HTTP 429)
q.put(3);                    // or: block the producer until the consumer makes room
```

```java
for (int attempt = 1; attempt <= maxAttempts; attempt++) {
    try { handler.accept(record); return Outcome.PROCESSED; }
    catch (RuntimeException e) { last = e; }
}
dlq.add(record, reason, maxAttempts);       // park it, keep the partition moving
```

An unbounded buffer between a fast producer and a slow consumer only moves the failure into the heap. A bounded one
forces the decision: slow the producer down, or reject. Kafka consumers are pull-based, so a slow consumer simply polls
less often and the log absorbs the difference (lag grows); that is back-pressure by design.

A "poison" message that always throws would block everything behind it in its partition forever if retried endlessly.
After N attempts it is moved to the DLQ together with the reason, and the consumer continues.

**Lesson:** both mechanisms convert an unbounded failure into a bounded, visible one. Alert on lag and DLQ depth, and
treat a DLQ as a work queue for humans: a DLQ nobody reads is a quiet way to lose data.

## Example 7 — CDC and the outbox (no code, the reasoning)

Dual write problem: the order service writes the order to Postgres and then publishes `OrderPlaced` to Kafka. A crash
between the two leaves a committed order with no event, or an event for a rolled-back order.

Two standard fixes, both ending in at-least-once delivery plus the idempotent consumer above:

1. **Outbox pattern**: insert the event into an `outbox` table in the *same* transaction as the order; a relay publishes
   rows and marks them sent.
2. **Change Data Capture (e.g. Debezium)**: read the database's transaction log and turn committed row changes into
   events. The outbox table is often the thing being captured, which removes the polling relay.

**Lesson:** never try to make two systems commit together by hand. Make one system the source of truth, and derive the
other from its committed log.
