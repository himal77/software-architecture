# Day 25 — Read Replicas, Replication Lag and Failover
**Chapter 5: Database Internals | Date: 2026-12-19**

Learning session (no Tradewind code). Protocol used today: one question at a time, judge, clarify with real SQL/code,
ask for doubts, advance only when the learner has none.

---

## Revision quiz (12 questions) — average 3.25/10

| Q | Topic | Score | Main gap |
|---|---|---|---|
| 1 | Write skew | 3 | Named it "read uncommitted"; didn't see that writes hit different rows, so no row conflict |
| 2 | Deadlock + lock ordering | 6 | Timeline right; missed Postgres detection (`40P01`, `deadlock_timeout`) and the consistent-order rule |
| 3 | Partial index | 4 | Idea right, syntax wrong; indexed `created_at` instead of `id`; no size ratio |
| 4 | `@Transactional` pitfalls | 6 | Self-call reason wrong (same class, proxy bypassed); checked-exception commit right |
| 5 | `synchronous_commit` | 4 | Thought the ack waits for the table write; actually waits for WAL fsync. `off` keeps atomicity, gives up durability |
| 6 | Resilience stack | 5 | Order BCRT right; timeout is **per attempt**, not a final stage |
| 7 | Saga / 2PC / outbox | 0 | Skipped |
| 8 | Push vs polling | 4 | Answered a different question (why not Kafka in the browser) |
| 9 | MVCC | 0 | Skipped |
| 10 | Consistent hashing | 0 | Skipped |
| 11 | Pagination | 4 | Idea right; no SQL, no downsides |
| 12 | B-tree vs LSM | 3 | Fan-out ~300 (4 levels at 1B), not 31.6k; tombstones unknown |

Pattern: the learner often has the **idea** but misses the **mechanism or the numbers**. Re-ask in a few days:
MVCC, sagas/outbox, consistent hashing, LSM tombstones.

### Corrections worth keeping
- **A snapshot** = `xmin:xmax:xip_list` (`pg_current_snapshot()`); a row version is visible if its creator is committed as of
  the snapshot and its deleter isn't. Commit status lives in `pg_xact`, cached as hint bits on the tuple.
- **Partial index** and generic plans: a bound parameter only defeats it if `plan_cache_mode` forces generic plans
  (corrects the Day 24 statement).
- **Resilience order:** course default Bulkhead > Breaker > Retry > Timeout. Resilience4j default (from memory, not verified
  against docs) is Retry > Breaker > RateLimiter > TimeLimiter > Bulkhead; it trips the breaker sooner because it counts
  attempts, not requests. Know which you chose and why.
- **`hash % N`** moves N/(N+1) of keys (80% for 4 to 5). A ring with ~200 vnodes moves ~20% (1/(N+1)), all to the new node.
  A hot key is not fixed by consistent hashing; split it (needs far more sub-keys than shards: 8 sub-keys over 4 shards still
  left 43% on the busiest shard).
- **Offset pagination** reads and discards `offset` rows (linear cost) and duplicates/skips rows when data shifts. Use keyset
  `(created_at, id) < (?, ?)` with a tie-breaker and an opaque cursor; costs: no jump to page N, no cheap total.

---

## New content: read replicas and replication

### Step 1 — How replication works
A replica receives the primary's **WAL stream** (Day 21) and replays it. Async by default: the primary acknowledges after its
own WAL flush and does not wait. The gap is **replication lag**.

```sql
-- primary
SELECT client_addr, pg_wal_lsn_diff(pg_current_wal_lsn(), replay_lsn) AS lag_bytes, replay_lag FROM pg_stat_replication;
-- replica
SELECT now() - pg_last_xact_replay_timestamp();
```

### Read-your-writes (user can't see their own write)
| Strategy | Exact? | Cost |
|---|---|---|
| Read primary for N s after a write | guess | none |
| **LSN token**: `pg_current_wal_lsn()` after commit; read a replica only if `pg_last_wal_replay_lsn() >= token` | exact | extra query |
| Always read own data from primary | exact | less read scaling |
| `synchronous_commit = remote_apply` | exact | slower writes |

Sticky sessions fix **monotonic reads**, not read-your-writes (the sticky replica can still be behind).

### Step 2 — Other pitfalls
- **Monotonic reads:** random replicas with different lag make time go backwards. Pin a user to one replica.
- **Lag growth + recovery conflict:** `ERROR: canceling statement due to conflict with recovery`. `max_standby_streaming_delay`
  (default 30 s) vs `hot_standby_feedback` (no cancels, but primary can bloat). Put analytics on its own replica.
- **Failover with async replication loses `lag x write rate`** of acknowledged commits (50/s x 40 ms = 2 orders; 500/s = 20).
  Promote the replica with the highest `pg_last_wal_receive_lsn()`.
- **Synchronous replication:** `synchronous_standby_names = 'ANY 1 (replica_b, replica_d)'`, `synchronous_commit = on`.
  Cost: +1-3 ms per commit across zones; writes stall if no sync standby is reachable. Needs 2+ replicas. A replica is not a
  backup: it replays mistakes too (PITR still needed).

### Step 3 — Design problem (Tradewind: 600 writes/s, 30k reads/s, no acknowledged order lost, 10-min reports)
Learner's answer scored 4/10: 1 primary + 3 replicas had no headroom; async violates "no loss"; sticky sessions don't give
read-your-writes; reports not on a dedicated replica; failover and monitoring too vague.

Reference design:
- 21k/s market data goes to a **cache** (1 s TTL), so DB reads are about 9.5k/s. At 50% utilisation per 10k-qps node: 2 replicas,
  +1 for N+1 = 3 serving replicas, +1 dedicated analytics replica, +1 primary = 5 nodes across 3 AZs.
- `ANY 1` synchronous standby in other zones; LSN-token routing with fallback to primary; analytics replica with
  `max_standby_streaming_delay = 15min`, `hot_standby_feedback = off`, excluded from sync and user routing.
- Failover with **Patroni + etcd** (leader lock in a consensus store): promote the most advanced sync replica, fence/rewind the
  old primary, apps reconnect through a proxy.
- Monitor: replay lag, number of sync standbys connected, fallback-to-primary rate, WAL retention/slots, recovery-conflict
  cancellations, failover events.
- Stress tests: both sync replicas down stalls writes (a business decision); a lag spike sends all reads to the primary and can
  overload it, so shed load.

### Step 4 — Case study: GitHub, 21 Oct 2018
(Source: GitHub's post-incident analysis; figures as read via a fetch summary, verify before quoting.)
A 43-second link loss between the East Coast hub and primary DC. Orchestrator (Raft) failed MySQL clusters over to the West Coast.
Both coasts then held writes the other lacked (e.g. 954 writes on one busy cluster), the apps couldn't tolerate cross-country
latency, and a safe failback was impossible. GitHub chose **data integrity over availability**: 24 h 11 min degraded, no user
data lost. Fixes: don't promote across regions, work toward active/active/active, invest in chaos testing.

Lessons: bound what automated failover may do; a short blip can mean a long recovery because cost scales with divergence;
quorum isn't enough; integrity-vs-availability is a business decision made in advance; test failure on purpose.

Our design vs the incident: sync replication in one region prevents the lost-acknowledged-writes problem and an isolated old
primary can't acknowledge commits. Remaining risks: fencing window, both sync replicas down, async DR region, etcd quorum loss
(Patroni primaries demote by default, from memory), fallback overload, untested app failover behaviour.

---

## Follow-ups
- Re-ask: MVCC, saga/2PC/outbox, consistent hashing, LSM tombstones, resilience-stack reasoning (per-attempt timeout).
- Chapter 6 (Caching) will cover the cache that removes 21k reads/s from the database.
- Demo file `demos/live-price.html` (push vs polling, WebSocket frames) was built as a side lesson this session.

## Next session (Day 26)
NoSQL landscape: document (MongoDB), wide-column (Cassandra), key-value (Redis), graph (Neo4j). When to choose each, and the
trade-offs against Postgres. Start with the daily revision quiz, one question at a time.
