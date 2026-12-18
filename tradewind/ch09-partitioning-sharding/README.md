# Chapter 9 Project — Sharding Tradewind's Accounts and Wallets

**Platform feature:** placing Tradewind accounts and wallets across shards, and growing the shard count without downtime.
**Concepts verified:** hash-mod vs consistent hashing, virtual nodes, range and directory partitioning, hot keys,
scatter-gather queries, online resharding (dual-write, backfill, verify, cutover).

## Platform feature

One database no longer holds every account. Each account id is the partition key; a router decides which shard owns it.
Shards are in-memory maps, so you can see the placement logic and the migration protocol without any infrastructure.

## Concepts verified

- `hash % N` moves about 91% of keys when going from 10 to 11 shards; a consistent ring moves about 1/11.
- Virtual nodes shrink load imbalance (standard deviation falls as vnodes rise) and spread a failure's load.
- A replica set must consist of distinct *physical* nodes.
- Range partitioning keeps scans local but creates write hot spots on monotonic keys; a directory moves single tenants.
- A hot key is detected by its traffic share and split into k sub-keys; reads fan in and still sum exactly.
- Scatter-gather top-N equals the single-node answer, with each shard shipping only N rows.
- Dual-write + backfill (copy-if-newer) + verify + cutover loses no write, and the naive copy does.

## What you build

| Class | Concept it proves |
|---|---|
| `HashModShardRouter` | Why `hash % N` is cheap to write and expensive to resize. |
| `ConsistentHashRing` | Minimal key movement, virtual nodes, distinct-node replica sets. |
| `ShardMetrics` | Measuring moved fraction and relative standard deviation instead of guessing. |
| `RangeShardRouter` | Range partitioning, range splitting, the monotonic-key hot spot. |
| `DirectoryShardRouter` | Explicit key-to-shard map for exceptions (move one whale tenant). |
| `HotKeyDetector` | Share-of-traffic detection with a minimum sample size. |
| `KeySplitter` | Salting a hot key into k sub-keys and fan-in on read (injected suffix source). |
| `ScatterGatherQuery` | Local top-N per shard, global merge with a total order for ties. |
| `ShardedStore` | In-memory shards with versioned values, the substrate for migration. |
| `ShardMigration` | Ordered resharding protocol enforced as a state machine. |

## Run it

```bash
cd tradewind
mvn -f ch09-partitioning-sharding/pom.xml test
```

Expected: `Tests run: 18, Failures: 0` and `BUILD SUCCESS`. Seeded randomness, 100,000 keys, runs in about a second.

## Exercises (change the code, watch a test go red, then green)

1. **Break the ring.** In `ConsistentHashRing.addNode` use only one virtual node per physical node regardless of the
   constructor argument. Which tests fail? Print the relative standard deviation for 1, 10, 100, 500 vnodes and
   find where more vnodes stop paying off.
2. **Skip dual-write.** Make `startDualWrite` not call `store.startDualWrite(target)`. Which test catches the lost writes,
   and what does `verify()` report? Now move the key snapshot *before* dual-write starts and think about which writes are lost.
3. **Copy without the version check.** Change `copyIfNewer` to always overwrite. Which test goes red, and why can
   a retried backfill worker cause it in production?
4. **Split factor.** Run the hot-key test with 4, 8 and 32 splits and record the busiest-shard share. Why does 8
   splits over 4 shards not give an even spread, and what does that say about choosing k?

## Where this connects later

The caching chapter caches hot keys before they reach a shard; the transaction chapters replace cross-shard writes with sagas;
the replication chapter uses `replicasFor` as the replica placement rule; the capstone shards Tradewind's wallet
service with the ring and runs the migration when a shard is added.
