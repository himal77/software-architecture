# Read Replicas and Replication Lag
**Introduced:** Day 25

---

## What it is
A read replica is a copy of the primary that replays the primary's WAL stream and serves read-only queries. Replication is
asynchronous by default, so the replica is always slightly behind. That gap is **replication lag**.

```sql
SELECT client_addr, pg_wal_lsn_diff(pg_current_wal_lsn(), replay_lsn) AS lag_bytes, replay_lag
FROM pg_stat_replication;                                   -- on the primary
SELECT now() - pg_last_xact_replay_timestamp();             -- on a replica
```

## Pitfalls and fixes
| Pitfall | Symptom | Fix |
|---|---|---|
| Read-your-writes | User can't see their own new data | LSN token (`pg_current_wal_lsn()` after commit, compare with `pg_last_wal_replay_lsn()`), time window, or read own data from primary |
| Monotonic reads | Data goes backwards between requests | Pin the user to one replica |
| Recovery conflict | `canceling statement due to conflict with recovery`; lag grows | Separate analytics replica; tune `max_standby_streaming_delay` / `hot_standby_feedback` |
| Failover data loss | Acknowledged commits missing after promotion (`lag x write rate`) | `synchronous_standby_names = 'ANY 1 (...)'`; promote the replica with highest `pg_last_wal_receive_lsn()` |
| Split brain | Old primary still accepts writes | Fencing, leader lock in a consensus store (Patroni + etcd), `pg_rewind` |

## Design rules
- Don't send data that tolerates staleness to the database at all: cache it.
- Size replicas at about 50% utilisation, plus one for failure; give analytics its own replica.
- Synchronous replication costs write latency and needs 2+ replicas to keep writes available.
- A replica is not a backup: it replays mistakes too, so keep PITR.
- Bound what automated failover is allowed to do (GitHub, Oct 2018: cross-region promotion, 24 h 11 min degraded).
