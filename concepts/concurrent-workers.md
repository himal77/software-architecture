# Concurrent Workers: SKIP LOCKED and Advisory Locks
**Introduced:** Day 24

---

## The problem
Several replicas run the same job over the same table. Each row must be handled by exactly one worker,
and workers must not wait on each other.

## Options
1. Read then claim: race, two workers read the same rows. Broken.
2. `SELECT ... FOR UPDATE`: correct, but workers block each other and serialise.
3. `SELECT ... FOR UPDATE SKIP LOCKED`: locked rows are skipped; each worker gets a disjoint batch.

```sql
SELECT id FROM trade WHERE status = 'STUCK' ORDER BY id LIMIT 10 FOR UPDATE SKIP LOCKED;
```

- Lock held until COMMIT; a crashed worker's txn rolls back atomically and the rows reappear.
- DB rollback does not undo external calls: use idempotency keys.
- Keep the claim transaction short, no network calls inside.
- Intentionally incomplete view; no strict ordering across workers.

## Advisory locks
App-defined lock on a number, not tied to data. Use when ONE worker may do a task and there is no row.

```sql
SELECT pg_try_advisory_xact_lock(1001);   -- true = you won, false = skip
```

- Prefer transaction-level (`_xact_`): auto-release, no connection-pool trap.
- Not preserved across failover; no lease, a hung holder keeps it.
- Prevents overlap, not repetition: "once per day" needs a unique constraint on the run date.

## Rule of thumb
Pool of items to divide: SKIP LOCKED. One task for one worker: advisory lock (plus a constraint if it
must run only once). Scheduled once-only work on K8s: CronJob with `concurrencyPolicy: Forbid`.
