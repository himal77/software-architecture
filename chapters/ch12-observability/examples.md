# Chapter 12 — Worked Examples

Everything here exists, with tests, in the chapter project (`tradewind/ch12-observability`).

## Example 1 — The average says healthy, the p99 says otherwise

```java
var h = new Histogram(10, 100, 1000, 10000);          // milliseconds
for (int i = 0; i < 98; i++) h.observe(5);
h.observe(5000); h.observe(5000);                      // 2% of requests are very slow

h.sum() / h.count();   // 105 ms  -> the dashboard average looks fine
h.percentile(0.99);    // > 1000 ms -> one user in fifty waits seconds
```

The histogram stores only bucket counts, so memory is constant however much traffic arrives, and the buckets of
fifty pods can simply be added together. The percentile is an estimate (linear interpolation inside the bucket,
as PromQL `histogram_quantile` does), so its error is at most the width of the bucket: choose bucket bounds around
your SLO threshold (for example 100 ms and 300 ms) rather than evenly.

**Lesson:** alert and set SLOs on percentiles, not means; never average percentiles across instances, aggregate buckets instead.

## Example 2 — Cardinality: the label that bankrupts your monitoring

```java
var r = new MetricsRegistry(3);                         // at most 3 series per metric
r.counter("req", "h", Map.of("route", "/a"));           // ok
r.counter("req", "h", Map.of("user_id", "42"));         // CardinalityExceededException: unbounded label
```

```text
http_requests_total{route="/orders",status="200"} 3
```

Every distinct label combination is its own time series, kept in memory and on disk by the metrics backend.
`routes (30) x status (5) x method (4)` is 600 series: fine. Add `user_id` with 2 million users and it is 1.2 billion.
The guard refuses known-unbounded label names immediately and caps series per metric so a bug (for example a raw URL
with an id in the path used as a label) fails in test instead of taking Prometheus down.

**Lesson:** metrics are for low-cardinality aggregates; high-cardinality detail (user, order id, trace id) belongs in logs and traces.

## Example 3 — A correlation id on every line, without passing it around

```java
try (var scope = CorrelationContext.open("req-123")) {
    log.info("received");
    deepHelper(log);            // never receives the id as a parameter
}
// {"ts":"...","level":"INFO","service":"orders","correlation_id":"req-123","msg":"received"}
```

The id is stored in a request-scoped context and added by the logger, so a developer cannot forget it. The scope is
closed in `try-with-resources` and restores the previous value; on a pooled thread a forgotten cleanup would stamp
request A's id onto request B's lines, which is worse than no id. (On newer JDKs `ScopedValue` expresses exactly this
scoping and is preferable to a `ThreadLocal`.) JSON-per-line output lets a log pipeline index `correlation_id`
instead of regex-parsing prose; the logger also redacts keys such as `password` and `token`.

**Lesson:** make the right thing the default; cross-cutting concerns belong in infrastructure, not in each developer's memory.

## Example 4 — Trace context across services

```text
traceparent: 00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01
             ver  trace id (32 hex)                parent span (16 hex) flags (01 = sampled)
```

```java
var incoming = TraceContext.parse(headers.get("traceparent")).orElse(null);
var mine = incoming == null ? TraceContext.newRoot(rnd, true) : incoming.child(rnd); // same trace id, new span id
out.put("traceparent", mine.format());   // forget this line and the trace breaks into disconnected pieces
downstream.handle(out);
```

In the test, gateway -> wallet -> ledger produce three spans with one trace id, where each span's parent is the
previous span, and every log line carries the same correlation id. `parse` returns empty for anything malformed
(wrong lengths, all-zero ids, version `ff`, uppercase hex): a bad header from a client starts a new trace and never
fails the request. The sampled flag is inherited so a trace is either recorded everywhere or nowhere.

**Lesson:** use the W3C standard so any vendor's agent can join your trace; propagation is a property of every hop, and one missing hop cuts the trace.

## Example 5 — SLO, error budget and burn rate with real numbers

```java
var slo = new SloCalculator(0.999);                    // 99.9%
slo.allowedDowntime(Duration.ofDays(30));              // 43 min 12 s
slo.budgetRemaining(9_996_000, 10_000_000);            // 4,000 bad of 10,000 allowed -> 0.6 (60% left)
slo.burnRate(0.0144);                                  // 1.44% errors / 0.1% budget = 14.4
SloCalculator.budgetConsumed(14.4, Duration.ofHours(1), Duration.ofDays(30)); // 0.02 = 2% of the month's budget in one hour
```

Burn rate 1 means the budget lasts exactly the period; 14.4 means 30 days of budget would be gone in 50 hours (720 / 14.4).
The error budget turns reliability into a currency: while it is positive, ship features; when it is spent, spend the
effort on reliability.

**Lesson:** an SLO below 100% is a decision, not a failure; the remainder is the budget that pays for change.

## Example 6 — Multi-window, multi-burn-rate alerting

```java
new Rule(14.4, Duration.ofHours(1), Duration.ofMinutes(5),  PAGE)    //  2% of budget in 1h
new Rule(6,    Duration.ofHours(6), Duration.ofMinutes(30), PAGE)    //  5% in 6h
new Rule(1,    Duration.ofDays(3),  Duration.ofHours(6),    TICKET)  // 10% in 3d
```

A rule fires only if the long AND the short window exceed the threshold. The long window rejects blips; the short
window makes the alert clear within minutes of recovery. In the test an incident that is over (1h window still at 2%
errors, last 5 minutes clean) does not page, while a steady 0.15% error rate opens a ticket but wakes nobody.

**Lesson:** alert on how fast the budget is burning, not on raw error counts or CPU; page for what needs a human now, ticket for what does not.
