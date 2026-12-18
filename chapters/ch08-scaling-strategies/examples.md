# Chapter 8 — Worked Examples

Everything here exists, with tests, in the chapter project (`tradewind/ch08-scaling-strategies`).

## Example 1 — Why "smooth" weighted round robin

Three backends, weights 5, 1, 1. A naive scheduler repeats each node `weight` times: `a a a a a b c`. The big node takes
five requests back to back, then the small ones take one each. Smooth WRR keeps a running score per node:

```java
for (Backend b : backends) {
    int c = current.merge(b, b.weight(), Integer::sum); // everyone earns its weight
    total += b.weight();
    if (best == null || c > current.get(best)) best = b; // highest score wins
}
current.merge(best, -total, Integer::sum);               // winner pays the total
```

The result for seven requests is `a a b a c a a`: identical 5:1:1 ratio, no bursts.

**Lesson:** two algorithms with the same long-run distribution can have very different short-run behaviour. Test the
sequence, not only the ratio. Weights are for heterogeneous fleets (a mix of instance sizes during a migration).

## Example 2 — Least-connections beats round robin when requests are uneven

```java
Backend b = lb.pick();   // fewest in-flight requests among healthy backends
b.open();                // caller tracks the request's lifetime
// ... handle ...
b.close();
```

If one instance is slow (a noisy neighbour, a GC pause), its in-flight count rises and the balancer stops feeding it.
Round robin would keep sending it a full share and queue requests behind the slow ones.

**Lesson:** round robin balances *requests*; least-connections balances *work in progress*. Use the second when request
cost varies (report export next to quote lookup). Unhealthy nodes are filtered first in every strategy, and
`NoHealthyBackendException` is deliberate: the caller can return 503 rather than hit a dead node.

## Example 3 — Autoscaling: fast up, slow down

```java
int desired = (int) Math.ceil(currentReplicas * (metric / target)); // 4 replicas at 120% of a 60% target -> 8
...
if (desired > currentReplicas) return desired;                // scale up immediately
int stabilised = history.stream().mapToInt(Rec::desired).max().orElse(desired);
return Math.min(currentReplicas, stabilised);                 // scale down only if the WHOLE window agrees
```

With a 5-minute window, a spike at t0 keeps capacity at 8 even though the metric drops at t+1m; the count falls to 4 only
at t+6m when the spike has left the window. The test drives a fake clock, so "six minutes" costs nothing.

**Lesson:** the costs are asymmetric. Being late to scale up drops requests now; being late to scale down costs a few
instance-minutes. Without the window an oscillating load makes the fleet flap, and each new instance pays cold start,
cache warm-up and connection-pool ramp. This is the same idea as the Kubernetes HPA `stabilizationWindowSeconds`.
Autoscaling also needs a stateless service and a metric that tracks load (CPU, RPS per pod, queue depth).

## Example 4 — Read replicas and read-your-writes

Replication is asynchronous, so a user can save a setting, reload, and see the old value from a lagging replica.

```java
long token = router.write("alice");                  // primary position after Alice's write
router.read("alice");                                // -> "primary" (no replica has reached 'token')
router.replicaApplied("r1", token);                  // replication reports progress
router.read("alice");                                // -> "r1" (caught up, safe to use)
router.read("bob");                                  // -> any replica: Bob never wrote, staleness is acceptable
```

**Lesson:** replicas scale reads but give eventual consistency. Read-your-writes is a per-session guarantee, so only the
session that wrote pays the cost of reading from the primary, and only until replication catches up. Tracking a log
position (an LSN) is more robust than "use the primary for N seconds": a time guess breaks the moment lag exceeds N, and
clock skew cannot corrupt a position. Monitor lag itself (`router.lag("r1")`); sustained lag means the replica cannot keep up.

## Example 5 — A queue is a shock absorber, not extra capacity

```java
var q = new LoadLevelingQueue(100, 10_000);        // consumer drains 100 per tick, queue holds 10,000
var r = q.run(new int[] {0, 0, 1000});             // 1,000 requests arrive in one tick
r.maxDepth();                                      // 1000
Collections.max(r.processedPerTick());             // 100: downstream never exceeds its sustainable rate
r.ticksUntilEmpty();                               // 12
```

A second test sends 150 per tick against a drain of 100 with a small queue: it fills and starts rejecting.

**Lesson:** queue-based load leveling lets you size the slow downstream (settlement, e-mail, an external exchange API)
for the average rather than the peak, at the price of latency during the burst. If the average arrival rate exceeds the
drain rate no queue helps; you need more consumers or load shedding. Bound the queue so overload becomes explicit
back-pressure (HTTP 429/503) and not unbounded memory and latency.

## Example 6 — Back-of-envelope: how many replicas?

```java
CapacityPlanner.replicas(3000, 500, 0.7, 1);
// ceil(3000 / (500 * 0.7)) = ceil(8.57) = 9, plus one spare = 10
CapacityPlanner.utilisationAfterLoss(3000, 500, 10, 1);   // 3000 / (500 * 9) = 0.667 <= 0.7
```

The naive answer, 3000 / 500 = 6 instances, runs every node at 100% and has no tolerance for a single failure or a
rolling deploy.

**Lesson:** the per-instance number must come from a load test of your service, not a guess. Plan for a target
utilisation (60-70% is common because latency rises sharply near saturation), add N+1 for failure and deploys, and
check the post-failure utilisation explicitly. Vertical scaling (a bigger box) is simpler and has no coordination
cost but hits a ceiling and stays a single point of failure; horizontal scaling needs stateless services and a
balancer, which is exactly what this module models.
