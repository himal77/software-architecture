# Chapter 6 — Worked Examples

Everything here exists, with tests, in the chapter project (`tradewind/ch06-caching`). The running scenario is the
Tradewind quote cache: thousands of users watching the same few hundred symbols.

## Example 1 — LRU vs LFU: the scan that flushes your hot keys

```java
var lru = new LruCache<String, Integer>(2);
var lfu = new LfuCache<String, Integer>(2);
for (Cache<String, Integer> c : List.of(lru, lfu)) {
    c.put("HOT", 1);
    for (int i = 0; i < 5; i++) c.get("HOT");   // HOT is clearly popular
    c.put("cold1", 1);
    c.put("cold2", 1);                          // a one-off scan of rarely used symbols
}
lru.get("HOT");  // empty  - evicted, it was merely the "least recent"
lfu.get("HOT");  // 1      - survived, it was the most frequent
```

LRU's `LinkedHashMap(16, 0.75f, true)` gives O(1) get/put with almost no code, and recency is an excellent predictor
for most workloads, so it is the default. LFU wins when popularity is stable and scans are common (a "list all
markets" page). Its weakness is that old popularity never fades; real implementations such as TinyLFU age their
counters.

**Lesson:** an eviction policy is a bet about your access pattern. Pick the cheapest policy that matches the
pattern, and measure the hit ratio (`LruCache.hitRatio()`) before and after changing it.

## Example 2 — TTL with jitter: bounded staleness without a synchronized expiry

```java
var cache = new TtlCache<String, String>(clock, Duration.ofSeconds(100), 0.2, random);
cache.put("EARLY", "x");   // random = 0.0 -> expires at 100 s
cache.put("LATE",  "y");   // random = 1.0 -> expires at 120 s
```

```java
long extraMillis = (long) (ttl.toMillis() * jitterFraction * random.getAsDouble());
map.put(key, new Entry<>(value, clock.instant().plus(ttl).plusMillis(extraMillis)));
```

If a cold start loads 5,000 symbols in the same second with an identical TTL, they all expire in the same second
and the database receives 5,000 reloads at once. Adding up to 20% random extra spreads that wave out. Because both
the `Clock` and the random source are injected, the test is exact: it moves time by hand and never sleeps.

**Lesson:** TTL is the safety net of invalidation (staleness is bounded even if you forget to invalidate). Jitter
is a one-line defence against self-inflicted load spikes. Injecting time and randomness is what makes caching
logic testable.

## Example 3 — Stampede protection: N misses, one load

```java
CompletableFuture<Optional<V>> mine = new CompletableFuture<>();
CompletableFuture<Optional<V>> leader = inFlight.putIfAbsent(key, mine);
if (leader != null) return leader.join();      // follower: wait for the load already running
try {
    result = loader.apply(key);                 // only the leader gets here
    cache.put(key, result, ...);                // populate BEFORE removing the marker
    mine.complete(result);
} finally { inFlight.remove(key, mine); }
```

The test holds the loader open with a `CountDownLatch`, lets 32 threads pile up behind it, releases it, and asserts
`dbCalls == 1`. It holds even if a thread arrives late, because the leader double-checks the cache and a late
arrival simply hits it.

**Lesson:** a popular key expiring is the most dangerous moment for a database, because the cache is *suddenly
not there* exactly when the request rate is highest. Single-flight (request coalescing) fixes it inside one
process. Across many app servers you additionally use a distributed lock with a short lease, probabilistic early
refresh, or stale-while-revalidate (Example 5). Note that failures are shared with waiters but never cached.

## Example 4 — Cache penetration and negative caching

```java
var cache = cacheOver(k -> Optional.empty());           // the symbol does not exist
for (int i = 0; i < 1_000; i++) cache.get("NOPE");
// dbCalls == 1
```

```java
cache.put(key, result, result.isPresent() ? positiveTtl : negativeTtl);   // 60 s vs 5 s
```

Requests for keys that do not exist can never be answered from a normal cache, so every one hits the database. A
scanner or a bug can turn that into an outage. Caching "not found" absorbs them. The negative TTL is deliberately
much shorter than the positive one: if `NEWCOIN` gets listed a moment later, users should see it within seconds,
and the test `negativeEntryExpiresQuicklySoANewlyListedSymbolBecomesVisible` proves that trade-off.

**Lesson:** distinguish three failure modes by *what is missing*: stampede = one hot key expires; penetration =
keys that never exist; avalanche = many keys expire together or the cache dies. Other penetration defences: validate
the symbol format before touching the cache, or a Bloom filter of known keys in front of it.

## Example 5 — Stale-while-revalidate for the quote display

```java
if (age.compareTo(freshFor) < 0) return Optional.of(e.quote());             // fresh
if (age.compareTo(freshFor.plus(staleFor)) < 0) {                           // stale
    refreshInBackground(symbol);
    return Optional.of(e.quote());                                         // answer now, refresh later
}
return loadNow(symbol);                                                     // too old: block
```

A price that is 5 seconds old on a *display* is acceptable; a spinner is not. The service serves the old quote
immediately and refreshes behind the scenes, with only one refresh per symbol at a time, and keeps serving the stale
value if the refresh fails (stale-if-error) until it becomes too old. The same idea is the HTTP header
`Cache-Control: max-age=2, stale-while-revalidate=10`, which is how a CDN does it at the edge.

**Lesson:** pick a staleness budget *per use case*. The display may be seconds stale; the price used to **execute**
an order must come from the authoritative source. Caching is a consistency trade-off made explicit, not a hidden
optimisation.

## Example 6 — Write-behind: speed in exchange for a loss window

```java
var b = new WriteBehindBuffer<String, Integer>(clock, 3, Duration.ofMinutes(1), batches::add);
b.put("A", 1); b.put("B", 2); b.put("C", 3);     // third write reaches the batch size: ONE batch of 3 goes to the DB
b.put("D", 4); b.put("E", 5);                    // acknowledged, only in memory
b.crash();                                       // -> [D, E] are gone
```

Writes to the same key coalesce (200 updates to `BTC` become one row), batches are cheaper than single inserts, and the
caller never waits for the disk. The cost is exactly what the crash test asserts: at most one batch (or one
`maxDelay`) of acknowledged writes can be lost. That is fine for view counters and last-seen prices and unacceptable for
wallet balances.

**Lesson:** the four write patterns are a durability dial. Cache-aside (write DB, delete cache) is the safe
default. Write-through (write cache and DB together) keeps them aligned at the cost of write latency. Write-behind buys
throughput by lending out durability. Read-through is cache-aside with the loader moved into the cache library. Always
ask: *what is the worst thing that happens if this process dies right now?*
