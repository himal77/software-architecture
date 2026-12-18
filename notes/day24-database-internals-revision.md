# Day 24 — Database Internals: Revision + Concurrent Workers
**Chapter 5: Database Internals | Dates: 2026-10-08 (Q1-Q6), 2026-12-17 (Q7-Q12 + new content)**
**Status: complete. Revision quiz 12/12 asked; new content (SKIP LOCKED, advisory locks) taught.**

Context: first session after a two-month gap. This session is **learning only** — the trading-platform
build runs in a separate session. Pace is slow and detailed, no compression of the curriculum.

---

## Quiz results — Q1-Q6 (2026-10-08): 5.8/10 average

| Q | Topic | Score |
|---|---|---|
| 1 | Why Cassandra writes are faster than Postgres | 6/10 — "append" correct, but attributed speed to skipping ACID/locks |
| 2 | Cassandra DELETE / tombstones | 5/10 — right idea, missing name, reason, and why slower |
| 3 | B-tree page reads at 1B rows | 6/10 — fan-out correct, no number, no reason for the fan-out |
| 4 | Postgres commit durability sequence | 4/10 — named WAL, did not walk through the sequence |
| 5 | Other uses of the WAL | 9/10 — PITR + streaming replication correct; CDC missing |
| 6 | Composite index column order | 5/10 — chose correctly, reasoned from "uniqueness" (wrong) |

Q7-Q12 were answered on 2026-12-17 — see below.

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

---

## Quiz results — Q7-Q12 (2026-12-17): about 1.8/10 average

| Q | Topic | Score |
|---|---|---|
| 7 | MVCC: reader during uncommitted update, dirty read | 5/10 — right answer (old value), no mechanism; named the isolation level, not the problem |
| 8 | Write skew | skipped (0) |
| 9 | Deadlock + lock ordering | 4/10 — mutual blocking right, thought reads lock, no rule given |
| 10 | Partial index on outbox | 2/10 — proposed a full (status, time) index; size ratio and query rule unknown |
| 11 | Spring `@Transactional` pitfalls | skipped (0) |
| 12 | `synchronous_commit = off` | skipped (0) |

Pattern: knows the *what*, not the *why/mechanism*. Day 22-23 material has not consolidated after the
gap. For revision, always answer with a reason attached.

## 7. MVCC: what a reader sees (Q7)

Every row version carries `xmin` (creating txid) and `xmax` (deleting/replacing txid, 0 if live).
UPDATE does not modify in place: it stamps the old version's `xmax` and inserts a new version.

```
[balance=100 xmin=10 xmax=20]   old version, replaced by txid 20
[balance=50  xmin=20 xmax=0 ]   new version
```

Reader B checks versions against its snapshot: txid 20 is uncommitted, so the `xmax=20` stamp is
ignored (old version visible) and the `xmin=20` version is skipped. B sees 100, no locks, no waiting.
**Readers don't block writers, writers don't block readers.** Dead versions after commit = bloat -> VACUUM.

The opposite problem is a **dirty read**. READ UNCOMMITTED is the *level* that allows it. Postgres has
no real READ UNCOMMITTED (it behaves as READ COMMITTED), so dirty reads never happen in Postgres.

## 8. Write skew (Q8)

Two transactions read the same facts and write **different rows**; each is valid alone, together they
break an invariant (two doctors both go off call -> nobody on call). No row-level conflict, so
REPEATABLE READ does not catch it (it does catch lost update = same row).

- Stopped by **SERIALIZABLE** (SSI, aborts with `40001`, app must retry).
- Without raising the level: `SELECT ... FOR UPDATE` on the rows the decision read; materialise the
  conflict into one shared row; a constraint; an advisory lock.

## 9. Deadlocks and lock ordering (Q9)

Plain `SELECT` takes no row lock in Postgres. Locks come from UPDATE / `FOR UPDATE`, and they are
exclusive; writers **wait**, they are not denied.

```
T1 locks A, T2 locks B, T1 wants B (waits), T2 wants A (waits)  -> cycle
```

Postgres detects it after `deadlock_timeout` (1 s), aborts one txn with `40P01`; app must retry.
**Rule: acquire locks in one global order (e.g. ascending id).** A cycle needs someone holding a
higher lock waiting for a lower one; ordering makes that impossible.
`SELECT ... WHERE id IN (:a,:b) ORDER BY id FOR UPDATE`. Retry stays as the safety net.

## 10. Partial index (Q10)

```sql
CREATE INDEX idx_outbox_pending ON outbox (id) WHERE status = 'PENDING';
```

Only matching rows get entries: 50M rows / 5k pending = ~10,000x fewer entries. Stays in RAM, cheaper
writes (a row leaves the index when it becomes SENT), less bloat. The query must repeat the predicate
(`status = 'PENDING'` as a literal). Gotcha: a bound parameter in a generic prepared plan may not match
the partial index, so use the literal in a native query.

## 11. Spring `@Transactional` pitfalls (Q11)

1. **Self-invocation** skips the proxy -> no transaction (move to another bean / TransactionTemplate).
2. **Checked exceptions commit** by default; only unchecked roll back (`rollbackFor`; swallowed
   exceptions never reach Spring).
3. **Never hold a transaction across a network call**: pins a connection and row locks for the whole
   round trip, drains the pool, and an HTTP call can't be rolled back. Use the outbox pattern.

## 12. `synchronous_commit = off` (Q12)

ACK is sent once the commit record is in the WAL buffer, **without waiting for fsync**; the WAL writer
flushes every ~200 ms. Keeps consistency, atomicity and commit ordering; gives up **durability** for
the last ~0.2-0.6 s of acknowledged commits. Not `fsync = off` (that can corrupt the database).
Fine for clicks/logs/metrics; never for wallet or trade writes. Settable per transaction
(`SET LOCAL synchronous_commit = off`).

---

## NEW CONTENT: concurrent workers on shared data

Problem: several replicas run the same recovery job over the same table; each row must be processed by
exactly one worker, without workers waiting on each other.

| Approach | Result |
|---|---|
| Read then claim (SELECT, then UPDATE) | Race: two workers read the same ids. Broken |
| `SELECT ... FOR UPDATE` | Correct but workers serialise; 3 pods = 1 worker |
| `FOR UPDATE SKIP LOCKED` | Locked rows skipped, each worker gets a disjoint batch. Standard answer |

```sql
SELECT id FROM trade WHERE status = 'STUCK' ORDER BY id LIMIT 10 FOR UPDATE SKIP LOCKED;
```

Notes: the lock lives until COMMIT; a crashed worker's connection drops, its transaction rolls back
atomically (no partial update) and the rows become visible again. Detecting a dead connection is not
instant if the network is cut (TCP keepalive, `idle_in_transaction_session_timeout`). Rollback covers
the DB only: an external call already made will be retried, so recovery needs an **idempotency key**.
Keep the claim transaction short; do slow work outside it. SKIP LOCKED gives an intentionally
incomplete view (fine for queues, wrong for reports) and no strict cross-worker ordering.

**Advisory locks:** application-defined locks on an arbitrary number, not tied to any row; advisory
because every participant must choose to check them. Use when only ONE worker may do a task and there
is no row to lock.

- `pg_try_advisory_xact_lock(key)` returns true/false immediately, auto-released at commit/rollback.
  Prefer it over session-level `pg_advisory_lock` (**connection-pool trap**: the unlock may go out on
  a different connection).
- Limits: keys are shared database-wide; not preserved across failover; no lease/timeout, a hung
  holder keeps the lock (use `statement_timeout`, `lock_timeout`).

| | SKIP LOCKED | Advisory lock |
|---|---|---|
| Locks | existing rows | arbitrary number |
| Use | divide a pool of items among workers | one worker for one task |

**Once vs one-at-a-time:** an advisory lock prevents overlap, not repetition. "Run once per day" needs
durable state: `INSERT INTO report_run(report_date) ... ON CONFLICT DO NOTHING`; the unique constraint
is the real guarantee. Prefer a constraint that makes the wrong thing impossible over a lock that makes
it unlikely. On K8s, a CronJob with `concurrencyPolicy: Forbid` is often cleaner.

Check questions: crash of the lock holder 8/10 (said "partial update", which is wrong); Task A =
SKIP LOCKED, Task B = advisory lock 6/10 (right choices, no reasons, missed the "once" catch).

---

## Follow-ups for tomorrow's revision

- Write skew, partial index, Spring pitfalls, `synchronous_commit`: re-ask and demand a reason.
- MVCC `xmin`/`xmax` walk-through; dirty read vs READ UNCOMMITTED.
- Chapter 5 remaining: Days 25-28 (topics not yet planned in notes).
