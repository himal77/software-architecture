# Chapter 11 Project — Keeping Tradewind Running When Parts Fail

**Platform feature:** fault-tolerance toolkit: leader election, fencing, failover, degradation, retry budgets,
dead-letter handling, a chaos harness and disaster-recovery maths.
**Concepts verified:** leases and fencing tokens, failure detection and failover, graceful degradation, bounded
retries, dead-letter queues, chaos engineering with invariants, RPO/RTO.

## Concepts verified

- At most one leader at a time, and a paused ex-leader is stopped by the RESOURCE through fencing tokens.
- A heartbeat timeout promotes a healthy replica; a recovered old primary does not steal the role back.
- Degrade instead of fail: stale-but-flagged quotes and a read-only switch.
- Retries are a bounded fraction of traffic, so an outage is not hammered into a bigger one.
- Poison messages are parked with a reason and can be redriven.
- A seeded chaos run proves the invariant: no accepted order is lost; each ends FILLED or REJECTED.
- RPO comes from copy frequency, RTO from detection plus restore.

## What you build

| Class | Concept it proves |
|---|---|
| `LeaseStore` | Expiring locks with monotonically increasing fencing tokens, driven by an injected `Clock`. |
| `LeaseLeaderElection` | Campaign/renew loop; `believesLeader()` (can be stale) vs `isLeader()` (the truth). |
| `FencedResource` | The resource rejects writes carrying an older token: the split-brain pause scenario. |
| `FailoverGroup` | Heartbeat timeout, promotion of the freshest healthy replica, epochs, no flapping. |
| `GracefulDegradation` | Bounded stale-quote fallback and a feature-flag style read-only mode. |
| `RetryBudget` | Retries earn/spend tokens as a fraction of requests; caps retry storms. |
| `DeadLetterHandler` | Bounded attempts, DLQ with reason, redrive. |
| `FailureInjector` | Seeded latency/exception injection; replayable chaos without sleeping. |
| `ResilientOrderService` | The system under chaos: record first, always end in a terminal state. |
| `RpoRtoCalculator` | Backup interval and restore time turned into RPO and RTO, checked against targets. |

## Run it

```bash
cd tradewind
mvn -f ch11-fault-tolerance/pom.xml test
```

Expected: `Tests run: 32, Failures: 0` and `BUILD SUCCESS`. No Docker, no network, no sleeps.

## Exercises (change the code, watch a test go red, then green)

1. **Remove fencing.** In `FencedResource.write`, delete the token comparison. Which test fails? Explain why the
   lease alone could never have prevented that write.
2. **Reuse tokens on re-grant.** In `LeaseStore.tryAcquire`, make an expired lease keep its old token for the same
   holder. Which test fails, and what real-world interleaving does it protect against?
3. **Retry storm.** Change `ResilientOrderService` to call the exchange in a plain 3-attempt loop without
   `RetryBudget`. Update the outage test to measure calls and watch the budget assertion go red.
4. **Tighten the SLO.** Add a test requiring that at 30% failure at least 90% of orders are FILLED. Tune the
   budget ratio and attempts until it is green, then check the total-outage test still protects the dependency.

## Where this connects later

Leader election protects the single-writer components (matching, settlement). The retry budget and dead-letter
handler wrap the streaming consumers from Chapter 7, and the chaos invariant becomes a game-day check in the capstone
(Chapter 16). RPO/RTO targets feed the deployment decisions in the infrastructure chapters.
