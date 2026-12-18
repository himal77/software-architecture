# Chapter 5 Project — The Wallet Ledger and Transactional Outbox

**Platform feature:** the money core of *Tradewind*: wallets with a double-entry ledger, transfers that write the
ledger **and** an outbox event in one transaction, and a relay that publishes the outbox with several workers at once.
**Concepts verified:** MVCC snapshots and isolation levels, write skew, lost updates, optimistic vs pessimistic vs atomic
locking, deadlock avoidance by lock ordering, `FOR UPDATE SKIP LOCKED`, advisory locks, partial and composite indexes read
through `EXPLAIN`, CHECK constraints as backstops.

## Concepts verified

- A transfer is atomic across balances, two ledger rows and one outbox row; a failed transfer leaves none of them behind.
- Opposite concurrent transfers (A to B and B to A) deadlock when locks are taken in caller order (Postgres kills one with
  `40P01`) and never deadlock when both rows are locked in `ORDER BY id`.
- A read-modify-write silently loses an update; a `version` column turns it into a detectable conflict; a relative
  `UPDATE balance = balance + ?` avoids the read entirely.
- Write skew (the on-call doctors) really happens under `REPEATABLE READ`, and `SERIALIZABLE` stops it with SQLSTATE
  `40001`, which must be retried.
- Two relay workers claim disjoint outbox batches with `SKIP LOCKED`; plain `FOR UPDATE` makes the second worker wait.
- `EXPLAIN` proves the partial index `WHERE status='PENDING'` is used for that predicate and not for `'SENT'` or for a
  generic-plan parameter; a composite index follows the left-prefix rule.

## What you build

| Class / file | Concept it proves |
|---|---|
| `db/V1__ledger.sql` | `CHECK (balance >= 0)` backstop, double-entry `ledger_entry`, `version` column, partial index `outbox_pending_idx WHERE status='PENDING'`, composite index `(wallet_id, created_at)`. |
| `db/V2__on_call_roster.sql` | The write-skew teaching table. |
| `WalletRepository` | Ordered locking (`WHERE id IN (...) ORDER BY id FOR UPDATE`), the deliberately wrong unordered variant, optimistic `saveIfUnchanged`, atomic `creditAtomically`, outbox row in the same transaction. |
| `OutboxRelay` | `FOR UPDATE SKIP LOCKED` claiming, at-least-once publishing, rollback frees a crashed worker's rows. |
| `OnCallRoster` | Read a set, decide, write elsewhere: the shape of write skew. |
| `Tx` | Transaction template (rollback on any throwable) and `runSerializable` retry loop for `40001`. |
| `DbException` | Keeps the SQLSTATE; `isRetryable()` for `40001` and `40P01`. |
| `Migrations`, `Db`, `Wallet`, `OutboxMessage`, `OptimisticLockException`, `InsufficientFundsException` | Plumbing and domain exceptions (all unchecked so rollback is automatic). |

## Run it

The tests need a **real PostgreSQL 16** (SKIP LOCKED, isolation levels and `EXPLAIN` cannot be faked by H2).

With Docker running (Testcontainers starts `postgres:16-alpine` itself):

```bash
cd tradewind
mvn -f ch05-database-internals/pom.xml test
```

Against a Postgres you already run (the `public` schema of that database is **dropped before every test**, use a scratch DB):

```bash
docker run -d --name tw-pg -e POSTGRES_PASSWORD=test -e POSTGRES_DB=tradewind -p 55432:5432 postgres:16-alpine
export TRADEWIND_PG_URL=jdbc:postgresql://localhost:55432/tradewind   # optional TRADEWIND_PG_USER / TRADEWIND_PG_PASSWORD
cd tradewind && mvn -f ch05-database-internals/pom.xml test
```

Expected with a database: `Tests run: 24, Failures: 0` and `BUILD SUCCESS` (IndexPlanTest 4, IsolationTest 6, LedgerTest 5,
LockingStrategiesTest 3, OutboxRelayTest 6).

**Without Docker and without `TRADEWIND_PG_URL`** the database test classes are **skipped** (JUnit assumption), the report
shows `Tests run: 0` and the build still passes. A skipped suite proves nothing, so check the count. Concurrency tests use
latches and two-connection interleavings, never sleeps; the only waits are the server's own (`deadlock_timeout` is set to
50 ms for that session, `lock_timeout` to 100 ms).

## Exercises (change the code, watch a test go red, then green)

1. **Reintroduce the deadlock.** In `WalletRepository.transfer`, replace the single ordered `SELECT ... ORDER BY id FOR
   UPDATE` by two `SELECT ... WHERE id = ? FOR UPDATE` statements in `from, to` order. Run `LedgerTest`: the
   ordered-locking test should fail with `40P01`. Why does sorting remove the cycle?
2. **Fix the lost update three ways.** `LockingStrategiesTest.readModifyWriteWithoutProtectionLosesAnUpdate` documents the
   bug. Change `saveBlind` to `SELECT ... FOR UPDATE` inside one transaction, then to a `version` check, then to a relative
   update. For which one do you need a retry loop?
3. **Beat write skew without SERIALIZABLE.** In `OnCallRoster.goOffCall` lock the whole set first with
   `SELECT ... FROM doctor_oncall WHERE on_call FOR UPDATE`. Run the interleaving at `READ COMMITTED` from two threads (the
   second transaction will block, so use threads, not one thread). What changed about *what* is protected?
4. **Break the partial index.** Change the relay query to `WHERE status <> 'SENT'`, or change the index predicate to
   `status IN ('PENDING','SENT')`, and watch `IndexPlanTest` fail. Then state the rule the planner is applying.
5. **Make a worker die.** In `OutboxRelayTest`, make the publisher throw after publishing 2 of 5 messages. How many
   messages are delivered twice after the retry, and why is a consumer-side dedup (Chapter 4's CloudEvent id) mandatory?

## Where this connects later

Chapter 6 (caching) sits in front of these reads and has to cope with the same staleness the `READ COMMITTED` test shows.
Chapter 10 builds the saga and outbox patterns on this relay and ledger. Chapter 4's `CloudEvent` is what the relay should
publish. The capstone (Chapter 16) wires wallet, outbox and relay behind the order API.
