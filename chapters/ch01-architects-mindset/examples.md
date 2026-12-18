# Chapter 1 — Worked Examples

Short, runnable-in-your-head examples. Everything here also exists, with tests, in the chapter project
(`tradewind/ch01-architects-mindset`).

## Example 1 — Back-of-envelope: how big is it?

Question: *1 million daily users each make 10 requests. What QPS do we design for?*

```java
var e = new CapacityEstimator(1_000_000, 10, 100, 500, 5, 5);
e.averageQps();   // 10,000,000 / 86,400 = ~116 QPS
e.peakQps();      // x5 = ~579 QPS  <- this is what you size for, not the average
e.averageWriteQps(); // 100:1 read:write -> 1 write per 101 requests = ~1.1 writes/s
e.storageBytesPerYear() / 1e9; // ~18 GB/year -> fits on ONE database; no sharding needed yet
```

The point is the *conclusion*: 116 QPS and 18 GB a year is a single-node problem. Reaching for Kafka and
sharding here would be over-engineering, and being able to say so with numbers is the architect's job.

Rule of thumb to memorise: **1 million requests/day is about 12 QPS; 10 million/day is about 100 QPS.**

## Example 2 — Money is not a double

```java
System.out.println(0.1 + 0.2);                     // 0.30000000000000004
Money.of("0.10", "EUR").plus(Money.of("0.20", "EUR")); // Money[amount=0.30, currency=EUR]
```

In a trading platform a rounding error is a regulatory finding. `Money` pairs the amount with its currency and
refuses `EUR + USD`, so a whole class of bug cannot compile into a running system.

## Example 3 — Make invalid states unrepresentable

```java
public record Order(UUID id, String accountId, String symbol, Side side,
                    long quantity, Money limitPrice, Instant createdAt) {
    public Order {
        if (quantity <= 0) throw new IllegalArgumentException("quantity must be positive");
        // ... every rule lives in the constructor, exactly once
    }
}
```

Compare with a mutable bean plus a `validate()` method that callers must remember to invoke: the first design
makes the bug impossible, the second makes it likely. This is the architect's mindset in one pattern: move the
rule to where it cannot be forgotten.

## Example 4 — An ADR that is actually useful

```java
var adr = new Adr(1, "Use Postgres for the ledger",
        "We need ACID transfers between wallets.",
        "Use PostgreSQL.",
        List.of("MongoDB: weaker multi-document transactions"),
        List.of("Vertical scaling limits; we will shard by account later"));
adr.accept();
```

An ADR with no rejected alternative and no stated downside is a press release. `Adr` throws if you try to write
one. A year later nobody remembers *why*; the alternatives section is the only part that still helps.

## Example 5 — Critical vs non-critical path

```
POST /orders
  critical path (synchronous, must succeed before we answer):
      validate -> reserve funds -> persist order -> respond 202
  non-critical path (asynchronous, may fail and retry):
      send confirmation e-mail, update analytics, notify partner webhooks
```

If the e-mail provider is down, orders must still be accepted. Ask for every step: *"if this fails, should the
user's request fail?"* If not, take it off the critical path (a queue or an event).
