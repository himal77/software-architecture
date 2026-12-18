# Chapter 5 — Worked Examples

Everything here exists, with tests against a real PostgreSQL 16, in `tradewind/ch05-database-internals`.

## Example 1 — A transfer that cannot half-happen (ledger + outbox in one transaction)

```java
// WalletRepository.applyTransfer, inside ONE database transaction
adjust(c, from, amount.negate());          // UPDATE wallet SET balance = balance + ?, version = version + 1
adjust(c, to,   amount);
ledger(c, transferId, from, amount.negate());   // two rows, same transfer_id, sum = 0
ledger(c, transferId, to,   amount);
outbox(c, transferId, from, to, amount);        // INSERT INTO outbox ... status defaults to 'PENDING'
```

```sql
CONSTRAINT wallet_no_overdraft CHECK (kind = 'SYSTEM' OR balance >= 0)
```

**Lesson.** You cannot put Kafka inside a database transaction, so the event is written to a table in the same
transaction and published later by a relay (outbox pattern). If the transfer rolls back, the event never existed; if it
commits, the event will eventually be sent, at least once. The cached `balance` column plus its `CHECK` is also a
design decision: "no overdraft" derived from `SUM(ledger_entry)` is a multi-row invariant a constraint cannot enforce,
while a balance column makes it single-row. Keep both and test that they reconcile (balance equals the sum of the
wallet's entries). Our ledger is double-entry only within one currency; there is no balancing invariant across EUR and BTC,
so do not claim full double-entry for a multi-currency trade.

## Example 2 — Deadlock, and the fix that is just a sort

```java
// BROKEN: A->B locks 1 then 2, B->A locks 2 then 1
SELECT ... FROM wallet WHERE id = ? FOR UPDATE   -- first the source, then the destination

// FIXED: one statement, rows locked in id order whatever the direction of the transfer
SELECT id, currency, balance, version FROM wallet WHERE id IN (?, ?) ORDER BY id FOR UPDATE
```

```
tx1: lock wallet 1 ... wants wallet 2          tx2: lock wallet 2 ... wants wallet 1
-> after deadlock_timeout Postgres aborts one with SQLSTATE 40P01 and the other commits
```

**Lesson.** A deadlock needs a cycle of waiters. If every transaction acquires locks in the same global order, a cycle
cannot form: this is discipline, not configuration. The test proves both halves: with the unordered method, a latch freezes
both transactions after their first lock and exactly one gets `40P01`; with the ordered method, 200 opposite transfers
from two threads finish with no error and balances conserved. Postgres only *detects* deadlocks (after
`deadlock_timeout`, 1 s by default), it cannot prevent them, and the victim must retry. Also keep transactions short and
touch tables in a consistent order across the codebase.

## Example 3 — The lost update and its three fixes

```java
Wallet a = wallets.find(1);  Wallet b = wallets.find(1);       // both read 100
wallets.saveBlind(1, a.balance().add(10));                      // 110
wallets.saveBlind(1, b.balance().add(20));                      // 120, not 130: +10 vanished, no error
```

```sql
-- optimistic: 0 rows updated means somebody else won
UPDATE wallet SET balance = ?, version = version + 1 WHERE id = ? AND version = ?;
-- atomic: no read, no race
UPDATE wallet SET balance = balance + ?, version = version + 1 WHERE id = ?;
```

**Lesson.** Pick per row contention, not per codebase. Rare conflicts and you need the resulting value: optimistic
(version column, JPA `@Version`). Frequent conflicts on a hot row: pessimistic `FOR UPDATE`, or atomic SQL. A simple
increment: atomic SQL (the test runs 8 threads x 10 credits and loses nothing). Optimistic locking on a single treasury
row hit by thousands of trades per second is the classic mistake: nearly everyone loses the race, pays for the work, then
retries, a retry storm. And whatever you choose, keep a `CHECK` constraint as the backstop that makes corruption impossible.

## Example 4 — Write skew: invisible to REPEATABLE READ, stopped by SERIALIZABLE

```
T1: SELECT count(*) WHERE on_call  -> 2       T2: SELECT count(*) WHERE on_call -> 2
T1: UPDATE ... SET on_call=false WHERE name='alice'; COMMIT
                                              T2: UPDATE ... WHERE name='bob'; COMMIT
REPEATABLE READ: both commit, nobody on call   SERIALIZABLE: T2 fails with SQLSTATE 40001
```

```java
public <T> T runSerializable(int maxAttempts, Work<T> body) {
    for (int attempt = 1; ; attempt++) {
        try { return run(Connection.TRANSACTION_SERIALIZABLE, body); }
        catch (DbException e) { if (!e.isRetryable() || attempt >= maxAttempts) throw e; }
    }
}
```

**Lesson.** Isolation levels protect against reading wrong data; they do not automatically protect an invariant spanning
several rows. REPEATABLE READ only catches two transactions writing the SAME row (the test shows the second writer aborted
with 40001 in that case: first updater wins). The doctors write different rows, so nothing collides. Your options: SERIALIZABLE
(correct, but any transaction may abort, so every one needs a retry loop, and the retry re-reads and now correctly refuses),
materialise the invariant into one row a constraint can check, or lock the set explicitly. Note also what Postgres
does differently from the SQL standard: READ UNCOMMITTED does not exist (it is READ COMMITTED), and REPEATABLE READ
already prevents phantoms because one snapshot covers the transaction.

## Example 5 — Readers do not block writers (MVCC) and READ COMMITTED re-reads

```java
// READ COMMITTED: each statement takes a fresh snapshot
balanceIn(reader) -> 100;  creditAtomically(1, 50);  balanceIn(reader) -> 150    // legal: non-repeatable read
// REPEATABLE READ: one snapshot for the transaction
balanceIn(reader) -> 100;  creditAtomically(1, 50);  balanceIn(reader) -> 100    // old row version still visible
```

**Lesson.** An UPDATE never overwrites: it writes a new row version (`xmin` = creating transaction, `xmax` = the one that
superseded it) and every transaction sees only the versions valid for its snapshot. That is why the credit above never
waited for the open reader. The costs: dead versions pile up until VACUUM (which makes space reusable, not smaller on disk),
and a long-running or idle-in-transaction connection stops vacuum from removing anything it might still need. That is why
you never hold a transaction across a network call. A related Spring trap: two repository reads inside one
`@Transactional` method at READ COMMITTED may legitimately differ, so logic assuming they agree fails only under load. And
`@Transactional` does nothing on a `this.` self-call, rolls back only on unchecked exceptions by default, and `readOnly = true`
is a real optimisation, not a comment. (MVCC is concurrency; the write-ahead log is durability: two systems that both run
during every UPDATE.)

## Example 6 — Many relay workers, no coordination: SKIP LOCKED

```sql
SELECT id, aggregate_id, event_type, payload::text FROM outbox
WHERE status = 'PENDING' ORDER BY id LIMIT 5 FOR UPDATE SKIP LOCKED;
```

```java
claim(a, 5);  claim(b, 5);                    // b returns immediately with a DIFFERENT 5 rows
rollback / crash after claim                   // the rows are claimable again, no lease table
plain FOR UPDATE for the second worker         // blocks: lock_timeout 100 ms -> SQLSTATE 55P03
```

**Lesson.** Read-then-claim races, plain `FOR UPDATE` serialises the workers, `SKIP LOCKED` gives each a disjoint batch.
The view is intentionally incomplete, so a worker that sees zero rows has not finished: the concurrency test loops on
"is anything still pending", not on "did I get something". Rows are locked until commit and released automatically if the
worker dies, but rollback cannot undo an external call, so delivery is at-least-once and consumers must deduplicate.
Keep the claim transaction short and make no slow network calls inside it. For a task with no row to lock ("only one pod
runs the nightly job") use `pg_try_advisory_xact_lock(key)`: transaction-scoped, so there is no connection-pool trap where
the unlock goes out on another connection. It prevents overlap, not repetition ("once per day" still needs a unique constraint
on the run date).

## Example 7 — Read the planner: partial and composite indexes

```sql
CREATE INDEX outbox_pending_idx ON outbox (id) WHERE status = 'PENDING';
```

```
EXPLAIN ... WHERE status = 'PENDING' ORDER BY id LIMIT 10  -> Index Scan using outbox_pending_idx
EXPLAIN ... WHERE status = 'SENT'    ...                    -> no outbox_pending_idx (those rows are not in it)
PREPARE q(text) ...  WHERE status = $1; EXPLAIN EXECUTE q('PENDING')  [generic plan] -> no outbox_pending_idx
```

```sql
CREATE INDEX ON ledger_entry (wallet_id, created_at);   -- equality column first, range/sort column last
WHERE wallet_id = 7 ORDER BY created_at DESC LIMIT 10   -- index used, no Sort node
WHERE created_at > now() - interval '5 seconds'         -- leading column skipped: not used
```

**Lesson.** The outbox grows forever while ~200 rows are unpublished: index only those. A partial index is a tiny fraction of
the size of a full one and rows leave it when they become SENT, so writes stop paying for it. The planner can use it only
when it can prove the query implies the index predicate, which is why a bind parameter in a reused generic plan silently
loses it (fast in psql, slow in the app). Indexing `user_id` here would be the wrong answer. For composite indexes the rule is
left-prefix, no gaps, equality columns before range columns, with direction matching the ORDER BY. Always compare
estimated and actual rows in `EXPLAIN ANALYZE`; and remember every extra index multiplies write cost (5 indexes means 6 writes
per insert).
