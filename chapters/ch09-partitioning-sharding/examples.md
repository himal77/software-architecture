# Chapter 9 — Worked Examples

Everything here exists, with tests, in the chapter project (`tradewind/ch09-partitioning-sharding`).

## Example 1 — Why `hash % N` hurts when N changes

```java
String shard = "shard-" + Math.floorMod(Hashing.hash64(key), (long) shards);
```

Go from 10 to 11 shards. A key keeps its shard only if `h mod 10 == h mod 11`; of the 110 residues modulo 110 that holds for
10, so about 9% stay and **about 91% move**. The test asserts more than 85% over 100,000 keys. In production that is
a near-total rewrite of the data to add one machine.

**Lesson:** the placement function should depend on the data as little as possible. Note `floorMod`: the hash is a
signed long and a plain `%` can return a negative index. Also note the hash must be stable across JVMs and versions;
`Object.hashCode` is not, so the module uses FNV-1a with a murmur finaliser.

## Example 2 — Consistent hashing: only 1/(N+1) of keys move

```java
Map.Entry<Long, String> e = ring.ceilingEntry(Hashing.hash64(key)); // first node point clockwise
return (e != null ? e : ring.firstEntry()).getValue();               // wrap around
```

Adding an 11th node claims arcs just before its own points. The test measures roughly 9% of keys moving (ideal 1/11),
and asserts every moved key moved *to the new node*. Existing nodes never swap keys among themselves.

**Lesson:** consistent hashing does not remove data movement, it minimises it to the share the new node should own.
The same property makes node removal cheap: only the removed node's keys move.

## Example 3 — Virtual nodes tame the imbalance

With one point per node, arc lengths are random and some nodes own several times the average. With `v` points per node
the relative standard deviation of load falls roughly like `1/sqrt(v)`. The test measures 1, 10, 100 and 500 vnodes and
asserts the spread shrinks each time and is under 10% at 500.

```java
for (int i = 0; i < vnodes; i++) ring.put(Hashing.hash64(node + "#vn" + i), node);
```

**Lesson:** vnodes cost memory (a bigger ring map) and slow ring updates, so tune rather than maximise. They also spread
a failed node's keys across many survivors instead of dumping all of them on one neighbour, which could then fail in
turn. Replica sets must skip repeats (`replicasFor`) so two replicas are never two vnodes of the same machine.

## Example 4 — Range vs directory partitioning

```java
var r = new RangeShardRouter("s0").split(1_000, "s1").split(2_000, "s2");
r.shardFor(1_999L);   // s1
r.split(2_500, "s3"); // rebalance by splitting the hot tail
```

```java
dir.move("acct-42", "whale-shard"); // only this tenant moves; the test shows 1 of 5,000 keys changed
```

**Lesson:** ranges make scans local ("all orders in March") but monotonic keys send *all* new writes to the last range.
Hashing spreads writes but destroys scans. A directory gives total control for exceptions (one huge tenant) but
becomes a critical lookup on every request, so keep it small (store only overrides) and cache it. Real systems
combine these, for example hash on account id for wallets, range on time for the trade history.

## Example 5 — A hot key: salt it, then fan in

```java
String physical = splitter.writeKey("fee-wallet");           // "fee-wallet#17"
long total = splitter.sum("fee-wallet", k -> counters.getOrDefault(k, 0L)); // read: sum all sub-keys
```

In the test half of 20,000 seeded writes target one key, which puts over 50% of all traffic on one shard. Splitting into 32
sub-keys brings the busiest shard under 36% and the fan-in read recovers the exact count. Using 8 sub-keys over 4 shards
was measured at about 43%: with few sub-keys the ring's placement of them is itself uneven.

**Lesson:** splitting trades write throughput for read cost and only fits additive or mergeable data (counters,
sums, sets). It cannot give a single-row transaction on the hot key. Detect first (`HotKeyDetector` flags a key
above a traffic share, once enough samples exist), then split; and choose the split factor from the number of shards,
not from taste. Caching can also absorb hot reads before they reach a shard.

## Example 6 — Scatter-gather and why each shard returns only N rows

```java
for (ShardView s : shards) gathered.addAll(s.topN(n));
gathered.sort(ORDER);                         // value desc, then key asc: a total order
return gathered.subList(0, Math.min(n, gathered.size()));
```

The global top 10 can only contain rows that are in some shard's local top 10, so each shard ships 10 rows, not
thousands. The test compares against the single-node answer on 5,000 accounts with many tied balances; the explicit
tie-break keeps the result deterministic.

**Lesson:** this is correct only when each key lives on exactly one shard (during a migration it may be on two, so
de-duplicate). Latency equals the slowest shard and failures multiply, so scatter-gather suits reports, not the
hot path. If a query is frequent, change the partitioning or maintain a global secondary index. Cross-shard
transactions have the same cost problem: prefer designing so one account's operation stays on one shard, and use a saga
(compensating steps) rather than two-phase commit for transfers across shards.

## Example 7 — Resharding with no downtime and no lost write

```java
migration.startDualWrite();                 // 1. new writes go to old AND new placement (snapshot taken now)
while (migration.backfillStep(100) > 0) {}  // 2. copy existing data in batches; live traffic continues
migration.verify();                         // 3. must be empty
migration.cutover();                        // 4. flip reads/writes; old data still there for rollback
```

```java
if (existing == null || existing.version() < v.version()) m.put(key, v); // copy-if-newer
```

The test interleaves updates to already-copied keys, not-yet-copied keys and brand-new keys between batches, and after
cutover every key has its latest value. A second test shows the naive "copy then switch" approach: a write arriving
after the copy is simply absent from the new placement.

**Lesson:** the order matters. Dual-write must start *before* the snapshot, or there is a window nobody covers. The
backfill must be idempotent and version-aware so a retried worker cannot overwrite fresh data with stale data.
Verify before cutover, and keep the old data until you are sure. Not covered here: deletes (use tombstones, or the
backfill resurrects deleted rows).
