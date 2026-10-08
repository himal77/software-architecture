# Day 24 — Database Internals: Revision (new content not yet started)
**Chapter 5: Database Internals | Date: 2026-10-08**
**Status: revision quiz in progress (6 of 12 asked). New content for Day 24 starts next session.**

Context: first session after a two-month gap. This session is **learning only** — the trading-platform
build runs in a separate session. Pace is slow and detailed, no compression of the curriculum.

---

## Quiz results so far — 5.8/10 average over 6 questions

| Q | Topic | Score |
|---|---|---|
| 1 | Why Cassandra writes are faster than Postgres | 6/10 — "append" correct, but attributed speed to skipping ACID/locks |
| 2 | Cassandra DELETE / tombstones | 5/10 — right idea, missing name, reason, and why slower |
| 3 | B-tree page reads at 1B rows | 6/10 — fan-out correct, no number, no reason for the fan-out |
| 4 | Postgres commit durability sequence | 4/10 — named WAL, did not walk through the sequence |
| 5 | Other uses of the WAL | 9/10 — PITR + streaming replication correct; CDC missing |
| 6 | Composite index column order | 5/10 — chose correctly, reasoned from "uniqueness" (wrong) |

Q7 (MVCC: what a reader sees during an uncommitted update, and the name of the opposite problem)
was asked but not answered. **Ask it first next session.**

Observation: several answers were polished one-sentence definitions rather than the requested
walk-through. The quiz only helps if it shows what can be recalled unaided — rough answers in own
words are more useful, and show where to teach.

---

## 1. Why LSM writes are fast (Q1)

The speed difference does not come from skipping ACID. Even an insert-only Postgres table with no
constraints is slower than Cassandra, and Cassandra does not skip durability.

```
CASSANDRA WRITE (LSM)
  1. append to commit log                 -> sequential (durability)
  2. insert into memtable (RAM)           -> no disk I/O
  3. acknowledge
  later: flush memtable as one immutable SSTable -> one big sequential write

POSTGRES WRITE (B-tree / heap)
  1. append to WAL                        -> sequential (durability)
  2. find the right heap page; read it if not cached      -> random read
  3. modify the page in place
  4. for EVERY index: find the leaf page, modify, maybe split -> more random I/O
  5. dirty pages written back later at a checkpoint       -> random writes
```

Both append a log. In Postgres the WAL is only the safety copy and the real data must still be
placed into sorted structures; in Cassandra the append *is* the storage, and sorting is deferred
to compaction. **Cassandra defers the sorting; Postgres sorts at write time.**

Locking, MVCC bookkeeping and constraint checks are real extra costs in Postgres, but secondary.
Cassandra gives atomicity only within a partition. Its commit log syncs periodically by default
(about every 10 s) — like `synchronous_commit = off` — and survives a node crash only because the
data is replicated. The price: reads may check the memtable plus several SSTables.

## 2. Tombstones (Q2)

A DELETE appends a **tombstone** (a timestamped "deleted" marker). SSTables are immutable and the
row may sit in several files on several replicas, so a newer entry is the only way to express it.

```
SSTable 1: user-123 -> {name:"Alice"}  ts 100
SSTable 5: user-123 -> TOMBSTONE       ts 200   -> read compares timestamps, tombstone wins
```

Why a million deletes is slower: (1) a million new entries; (2) reads must scan past tombstones
(warn at 1,000 per read, abort at 100,000 by default); (3) space returns only at **compaction**,
and only after `gc_grace_seconds` (default 10 days).

Why the 10-day wait: a replica that was down during the delete could come back holding the old row;
if the tombstone were already purged, it would replicate the row back ("zombie").

Terminology: **flush** = memtable -> SSTable. **Compaction** = background merge that drops
tombstones. Not the same thing.

Postgres contrast: delete sets `xmax`, VACUUM reclaims, the table gets smaller eventually.
Cassandra gets bigger first.

**Correction made to earlier notes:** "prefer TTL over deletes" is too simple. For time-series
data use TTL **with TimeWindowCompactionStrategy**, so a fully expired window is dropped as a whole
file with no per-row tombstones.

## 3. B-tree depth and fan-out (Q3)

A node is one 8 KB page holding a few hundred keys (~300).

```
300^2 = 90,000 | 300^3 = 27,000,000 | 300^4 = 8,100,000,000   -> 4 levels cover 1B rows
1M rows -> 3 levels. 1000x more data costs about one extra read.
Binary tree: log2(1e9) ~ 30 levels. B-tree: ~4.
```

Fan-out is high *because* the unit of I/O is the page and each level costs one page read, so each
node is made as wide as one page allows. Root and upper levels stay cached in shared buffers, so a
lookup often costs about one real disk read. Cost on the write side: full pages **split**, and the
split can cascade upward.

> "High fan-out keeps the tree shallow, so a lookup costs 3 to 4 page reads even at a billion rows."

## 4. The commit sequence (Q4)

```
1. change made to the page in shared buffers (dirty); WAL record appended to the WAL buffer
2. COMMIT: commit record appended, then fsync() of the WAL to disk   <- the durability point
3. only then acknowledge the client
4. later, in the background: background writer / checkpointer writes dirty table pages
```

After a crash: find the last checkpoint and **replay the WAL forward (redo)**. Committed changes
whose pages never reached disk are re-applied. Transactions with no commit record are never marked
committed, so under MVCC they are invisible — nothing needs undoing.

Fast because (1) the critical-path write is sequential, (2) **group commit**: many near-simultaneous
commits share one fsync. Detail: `full_page_writes` logs a full copy of a page on its first change
after a checkpoint, to survive torn writes (8 KB page vs 4 KB OS writes).
`synchronous_commit = off` skips the wait in step 2.

## 5. What else the WAL powers (Q5)

| Feature | What it ships | Protects against |
|---|---|---|
| Streaming replication | physical WAL | machine failure, read scaling |
| PITR | archived WAL + base backup | human error, corruption |
| Logical decoding / CDC | WAL decoded into row events (Debezium -> Kafka) | not a safety feature; feeds other systems |

- **A replica is not a backup.** It replays the mistake too. Need both replication and PITR.
- Logical decoding is the WAL-based alternative to the outbox table: no polling, no dual write.
  Needs `wal_level = logical`.
- **Replication-slot hazard:** a slot makes Postgres retain WAL until the consumer reads it. A dead
  Debezium consumer means WAL piles up until the disk fills and the database stops. Monitor slot
  lag; drop abandoned slots.

## 6. Composite index column order (Q6)

Query: `WHERE account_id = ? ORDER BY created_at DESC LIMIT 20`.
A = `(account_id, created_at DESC)` is right; B = `(created_at DESC, account_id)` is wrong.

**"Put the more unique column first" is the wrong test.** With 10M entries and 100k accounts,
`created_at` is *more* unique than `account_id`, yet it must not lead. The rule is how the query
uses each column:

> **Equality columns first, then the column you sort or range over.**

With A, one account's rows are contiguous and already time-ordered: read ~20 entries and stop.
With B, entries of all accounts are interleaved by time, so Postgres walks from the newest entry
and discards other accounts' rows: about 2 million index entries for 20 results (account owns
~1 in 100,000), or the planner abandons the index.

Selectivity matters only when choosing the order among *several equality columns*.

**Correction made to earlier notes:** `DESC` in the index is not what removes the sort. Postgres
scans B-trees backwards, so an ascending index serves `ORDER BY ... DESC`. `DESC` only matters for
mixed directions (e.g. `created_at DESC, id ASC`). The column order does the work.

---

## Follow-ups for the PROJECT session (not done here)

- `trading-platform` ADR-005 and the wallet migration comment both say the index `DESC` columns
  "match the ORDER BY so no sort step is needed". Slightly overstated per the correction above;
  worth rewording. The index itself is fine.
- Recovery job in `trade-service`: several replicas run the same scan. The mechanism is
  `SELECT ... FOR UPDATE SKIP LOCKED` (and advisory locks). To be **taught here first** as a
  Chapter 5 topic, then applied in the project session.

## Next session

1. Q7 (MVCC / stale vs dirty), then Q8-Q12 from: optimistic vs pessimistic locking, write skew,
   deadlock lock ordering, partial indexes, Spring `@Transactional` pitfalls, `synchronous_commit`.
2. New Day 24 content: concurrent workers on shared data — `FOR UPDATE SKIP LOCKED`, advisory
   locks, and why they beat naive "read then claim" approaches.
