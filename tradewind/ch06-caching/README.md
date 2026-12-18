# Chapter 6 Project — The Market-Data Quote Cache

**Platform feature:** the quote cache of *Tradewind*. Thousands of users watch the same few hundred symbols; the
price feed and the database must not feel that load.
**Concepts verified:** eviction policies (LRU, LFU), TTL with jitter, cache-aside, single-flight stampede protection,
negative caching (penetration), write-behind and its data-loss trade-off, stale-while-revalidate.

## What you build

| Class | Concept it proves |
|---|---|
| `Cache` | One tiny contract so eviction policies are interchangeable. |
| `LruCache` | O(1) get/put, capacity-bounded, evicts least recently used; hit/miss/ratio statistics. |
| `LfuCache` | Evicts least frequently used (ties: least recent); resists one-off scans that flush an LRU. |
| `TtlCache` | Expiry via an injected `Clock` (no sleeps) and jitter via an injected random source (no synchronized expiry). |
| `CacheAside` | Application-managed lazy loading; **single-flight** (N concurrent misses = exactly one load); **negative caching**; invalidate-by-delete. |
| `WriteBehindBuffer` | Batches writes by size or age, coalesces per key, read-your-writes via `peek`; `crash()` documents the loss window. |
| `Quote`, `QuoteService` | Stale-while-revalidate: fresh / stale (serve + refresh in background) / too old (block); stale-if-error; one refresh per symbol. |

## Run it

```bash
cd tradewind
mvn -f ch06-caching/pom.xml test
```

Expected: `Tests run: 31, Failures: 0` and `BUILD SUCCESS`. No dependencies besides JUnit and AssertJ; no Redis, no
network, no test sleeps (time is a `MutableClock`, background work is a queue the test drains by hand).

## Exercises (change the code, watch a test go red, then green)

1. **Turn LRU into FIFO.** In `LruCache`, change the `LinkedHashMap` constructor's third argument from `true` to
   `false`. Which test fails? Explain in one sentence why a read must count as "use".
2. **Remove the stampede protection.** In `CacheAside.get`, make followers call the loader themselves instead of
   `leader.join()`. `stampedeCausesExactlyOneLoad` goes red; read the failure to see how many database calls
   32 threads produced. Restore it.
3. **Make "not found" immortal.** In `CacheAside`, cache empty results with `positiveTtl` instead of `negativeTtl`.
   Which test fails and what business problem (a newly listed coin stays "unknown" for a minute) does it model?
4. **Kill the jitter.** In `TtlCache.put`, set `extraMillis` to `0`. Which test notices? Then think: why is a
   *random* extra safer than a fixed offset per key?
5. **Extend.** Add a `WriteThroughCache` that writes to a sink first and the cache second, and write the test that
   proves a failed sink write leaves the cache unchanged.

## Where this connects later

Chapter 7's pipeline produces the candles that a CDN or this cache would serve. Chapter 8 (scaling) and Chapter 9
(sharding) revisit hot keys and consistent hashing for distributed caches. Chapter 11 (fault tolerance) reuses the
Clock-injection style and the stale-if-error idea. The capstone (Chapter 16) puts `QuoteService` in front of the feed.
