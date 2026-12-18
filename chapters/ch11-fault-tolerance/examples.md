# Chapter 11 — Worked Examples

Everything here also exists, with tests, in the chapter project (`tradewind/ch11-fault-tolerance`).

## Example 1 — A lease is a lock that expires

```java
public synchronized Optional<Lease> tryAcquire(String resource, String holder, Duration ttl) {
    var now = clock.instant();
    var current = leases.get(resource);
    if (current != null && current.expiresAt().isAfter(now)) {
        if (!current.holder().equals(holder)) return Optional.empty();     // someone else leads
        return Optional.of(renew(current, now, ttl));                      // same token: continuous leadership
    }
    long token = lastToken.merge(resource, 1L, Long::sum);                 // free or expired: NEW token
    ...
}
```

**Lesson:** a plain lock held by a crashed node blocks everyone forever; a lease heals itself when the holder
stops renewing. The cost is that leadership now depends on time, so the leader must renew well within the TTL
and everyone's clock assumptions matter. In production the store is etcd, ZooKeeper or a database row, never
an in-process map, but the contract (acquire, renew, expire, monotonic token) is the same. Injecting a `Clock`
is what lets the test advance 11 seconds without sleeping.

## Example 2 — The pause scenario and fencing tokens

```java
a.campaign();   ledger.write(a.fencingToken(), "A: write 1");   // A leads, token 1
clock.advance(Duration.ofSeconds(30));                          // A freezes in a long GC pause
b.campaign();   ledger.write(b.fencingToken(), "B: write 2");   // B takes over, token 2

a.believesLeader();   // true  <- A has no idea time passed
a.isLeader();         // false <- the store knows
ledger.write(a.fencingToken(), "A: stale write");   // throws StaleTokenException
```

```java
public synchronized void write(long token, T value) {
    if (token < highestToken) { rejected++; throw new StaleTokenException(token, highestToken); }
    highestToken = token; accepted.add(value);
}
```

**Lesson:** checking "am I still the leader?" before writing is a race: the pause can happen right after the
check. Only the resource being written can make the decision safely, because it sees every writer. This is why
fencing tokens (Kleppmann's classic argument) are the real defence against split brain, and why the lease alone
is not enough. The resource must support the check (a version column, a conditional write, a storage-layer
token), so choose resources that can.

## Example 3 — Failover by missed heartbeats, without flapping

```java
public Optional<String> evaluate() {
    if (primary != null && isHealthy(primary)) return Optional.of(primary);
    primary = lastHeartbeat.entrySet().stream().filter(e -> isHealthy(e.getKey()))
            .max(Map.Entry.<String, Instant>comparingByValue()).map(Map.Entry::getKey).orElse(null);
    if (primary != null) epoch++;
    return Optional.ofNullable(primary);
}
```

**Lesson:** a heartbeat timeout cannot distinguish a dead node from a slow one, so every timeout is a trade:
short means fast recovery but false failovers, long means fewer false alarms but longer outages. The test shows 10
seconds of silence tolerated and 20 seconds triggering promotion with a 15 second timeout. The recovered old
primary rejoins as a replica rather than reclaiming the role, because flapping creates more outages than it
prevents. The `epoch` increments on each promotion so downstream systems can reject traffic from an older term,
the same role the fencing token plays above.

## Example 4 — Graceful degradation: stale but honest

```java
} catch (Exception e) {
    var cached = cache.get(symbol);
    if (cached != null && Duration.between(cached.asOf(), clock.instant()).compareTo(maxStaleness) <= 0) {
        return new Quote(symbol, cached.price(), cached.asOf(), true);   // stale = true, always
    }
    throw new ServiceUnavailableException("no live or sufficiently recent quote for " + symbol, e);
}
```

**Lesson:** decide per feature what "degraded" means before the incident. Showing a 2-minute-old price flagged
as delayed keeps the app useful; showing a 6-hour-old price as current is a trading hazard, so the fallback is
bounded and the failure beyond the bound is explicit. The `readOnly` switch is the other lever: operators can
stop writes (orders) while reads continue, buying time during a database failover without taking the whole site
down. Degradation paths rot unless exercised, so they need tests like these and periodic game days.

## Example 5 — A retry budget stops the retry storm

```java
public synchronized void recordRequest() { requests++; tokens = Math.min(maxTokens, tokens + earnPerRequest); }
public synchronized boolean tryAcquireRetry() { if (tokens >= UNIT) { tokens -= UNIT; retries++; return true; } return false; }
```

100 requests against a dead dependency with "3 attempts each" would send 300 calls. With a 10% budget the test
observes about 100 + 10. **Lesson:** retries are extra load on something that is already failing, and when many
clients retry together they turn a brownout into an outage. Per-call limits do not fix this because they scale
with traffic; a budget ties retries to a fraction of real traffic. Real systems add exponential backoff with
jitter and only retry idempotent, transient errors; the budget is the global brake on top. A side lesson in the
code: tokens are counted in millionths because summing `0.1` ten times in a double gives 0.9999999999999999,
which silently granted one retry fewer than intended.

## Example 6 — Dead letters and the chaos invariant

```java
for (int attempt = 1; attempt <= maxAttempts; attempt++) {
    try { handler.accept(message); return true; } catch (RuntimeException e) { reason = ...; }
}
deadLetters.add(new DeadLetter(message, maxAttempts, reason));   // parked, with why
```

```java
var chaos = new FailureInjector(42, 0.3, 0.2, Duration.ofMillis(500), delays::add);   // seeded
for (int i = 0; i < 200; i++) service.submit("order-" + i);
assertThat(service.orders().values()).allMatch(s -> s == FILLED || s == REJECTED);   // the invariant
```

**Lesson:** a poison message must not block the queue or retry forever, and it must not vanish: the DLQ with a
reason and a redrive path turns a data problem into a ticket. Chaos engineering is the same discipline applied
to the whole service: state a steady-state invariant first ("no accepted order is lost"), then inject faults and
check it. A seeded random makes a failing chaos run replayable, and reporting latency to a sink instead of
sleeping keeps the test fast. Note that REJECTED is an acceptable outcome under a 100% outage; what the
invariant forbids is an order stuck in ACCEPTED. Finally, RPO and RTO frame what recovery must achieve:
`RpoRtoCalculator` shows nightly backups imply up to 24 hours of lost data, so a 15-minute RPO needs replication,
not a faster backup job.
