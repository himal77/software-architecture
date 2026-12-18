# Chapter 2 — Worked Examples

Everything here also exists, with tests, in the chapter project (`tradewind/ch02-distributed-systems`).

## Example 1 — The retried POST that must not buy twice

A trader taps "Buy 1 BTC". The request reaches the server and the order is created, but the 202 is lost on the way back. The
mobile client times out and retries. Without protection that is two orders.

```java
var store = new IdempotencyStore(clock, Duration.ofHours(24));
var service = new OrderSubmissionService(store, outbox);

service.submit("key-1", order);   // executes, returns Receipt[ACCEPTED]
service.submit("key-1", order);   // replay: returns the SAME receipt, executes nothing
service.storedOrders();           // 1
```

Inside `IdempotencyStore`, the key is *claimed before* the work runs:

```java
Entry existing = entries.compute(key, (k, old) ->
        (old == null || isExpired(old, now)) ? candidate : old);
if (existing != candidate) {
    if (!existing.fingerprint().equals(payloadFingerprint)) throw new ConflictingIdempotencyKeyException(key);
    return (T) existing.result().join();   // replay, or wait for the attempt still in flight
}
```

**Lesson.** The network offers at-most-once or at-least-once, never exactly-once. A *server-side memory of keys* converts
at-least-once delivery into an exactly-once **effect**. Three details separate a toy from a correct implementation:
claim the key before executing (a retry that races the first attempt must wait, not run twice), store a payload fingerprint
(same key with a different body is a client bug, answer 422), and release the key when the attempt fails (otherwise a transient
database error is replayed forever).

## Example 2 — "Which write came later?" Wall clocks cannot answer

Replica B's clock runs 300 ms fast. It writes at real time 700, replica A writes at real time 1000, and a last-write-wins rule
compares timestamps:

```java
long writeOnA = 1_000;
long writeOnBTimestamp = 700 + 300;                 // skewed clock says 1000
String winner = writeOnBTimestamp >= writeOnA ? "B" : "A";   // "B": A's later write silently disappears
```

Logical clocks do not use real time at all:

```java
var a = new LamportClock(); var b = new LamportClock();
long sent = a.tick();
b.receive(sent) > sent;     // always true: a receive is ordered after its send
```

**Lesson.** Never use wall-clock time to order events across machines (skew, drift, NTP stepping backwards). Lamport
timestamps give a total order consistent with causality, which is what Kafka offsets give you per partition. But Lamport
numbers cannot say "these two events were unrelated", and that is exactly what you need to detect a conflict.

## Example 3 — Vector clocks detect the conflict that LWW hides

Two replicas start from the same cart version, then accept one write each while partitioned:

```java
VectorClock base = new VectorClock().increment("A");
VectorClock onA  = base.increment("A");   // user adds BTC on replica A
VectorClock onB  = base.increment("B");   // user adds ETH on replica B

onA.compare(onB);                          // CONCURRENT: neither saw the other
onA.merge(onB, "A").compare(onA);          // AFTER: the merged version supersedes both
```

**Lesson.** `compare()` has four answers, not three: `BEFORE`, `AFTER`, `EQUAL` and `CONCURRENT`. The fourth is the valuable
one. A system that can say CONCURRENT can hand both versions to the application (Dynamo's shopping cart merges them); a system
that cannot is forced to pick a winner and lose data. Note the clock is an immutable value so stored versions never change under you.

Quorums are the same trade-off in numbers:

```java
new Quorum(3, 2, 2).readsSeeLatestWrite();   // true: R + W > N, read and write sets overlap
new Quorum(3, 1, 1).readsSeeLatestWrite();   // false: fast and available, but stale reads possible
Quorum.crashesTolerated(4);                  // 1, the same as 3 nodes: even cluster sizes buy nothing
```

## Example 4 — A saga that compensates exactly what it did

Buying BTC touches the wallet service and the exchange gateway, each with its own database. One `@Transactional` cannot span
them, so Tradewind runs a saga: `reserve-funds -> place-order -> settle`, each step paired with its undo.

```java
List.of(
  SagaStep.of("reserve-funds", id -> wallet.reserve(id, order.notional()), wallet::release),
  SagaStep.of("place-order",   exchange::place,                            exchange::cancel),
  SagaStep.of("settle",        wallet::settle,                             id -> { }));
```

If `settle` fails the log shows:

```
do:reserve-funds  do:place-order  do:settle   undo:place-order  undo:reserve-funds
```

The failed step is not compensated (it never completed) and the completed ones are undone newest-first. If the exchange
rejects the order instead, only `reserve-funds` is undone.

**Lesson.** The compensation list is not "everything", it is *exactly the completed prefix, in reverse*. Because compensations
are new local transactions rather than rollbacks, they can fail too; the orchestrator therefore leaves the saga in
`COMPENSATING` and retries on the next run rather than forgetting funds that are still held.

## Example 5 — A crash mid-saga, and why every step must be idempotent

Progress is persisted after every step:

```java
step.execute(state.sagaId());
state = state.withCompleted(step.name());
store.save(state);                       // the saga log is the source of truth, not the orchestrator's memory
```

A new process calls `run("saga-1")` again and skips the persisted prefix. But there is a window *between* the wallet reserving
and the orchestrator saving: after a crash there, the step runs a second time. The test for this case shows the wallet
reserved once, not twice, because `reserve` is keyed by the saga id:

```java
public synchronized void reserve(String ref, Money amount) {
    if (reservations.containsKey(ref) || settled.containsKey(ref)) return;   // idempotent
    ...
}
```

**Lesson.** A saga gives you at-least-once *step execution*. The only way to get a correct outcome from that is idempotent steps
and compensations, with the saga id (or saga id plus step name) as the idempotency key. This is Example 1 again, one level down.
It is the same reason Temporal and Step Functions require idempotent activities.

## Example 6 — The outbox: write the event with the data, publish it later

```java
synchronized (tx) {                         // stands for ONE database transaction
    orders.put(order.id(), order);
    outbox.append("evt-" + order.id(), "OrderAccepted", payload);
}
```

A relay then publishes and *then* marks the row:

```java
publisher.publish(e);
store.markPublished(e.id());               // crash between these two lines => the event is published again
```

In the test, the relay dies right after the broker accepted `e3`. After restart the broker has seen `e1, e2, e3, e3, e4`: nothing lost,
one duplicate. A `DedupingConsumer` keyed on event id turns that into exactly-once processing.

**Lesson.** You cannot put Kafka inside a database transaction, so you put a *row* inside it and let a relay move it. Publish-then-mark
chooses duplicates over losses, because a duplicate is cheap to neutralise and a lost "funds deducted" event is unrecoverable.
The delivery guarantee is at-least-once; the exactly-once *effect* is the consumer's job.
