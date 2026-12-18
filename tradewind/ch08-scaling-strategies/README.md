# Chapter 8 Project — The Traffic Layer: Load Balancing, Autoscaling, Read Replicas, Queues

**Platform feature:** the traffic layer in front of Tradewind's services: how requests are spread over instances, how
the instance count follows load, how reads reach replicas safely, and how spikes are absorbed.
**Concepts verified:** load-balancing algorithms, health-aware routing, target-utilisation autoscaling with a
stabilisation window, read/write splitting with read-your-writes, queue-based load leveling, capacity maths with N+1.

## Platform feature

Tradewind's quote, order and wallet services run as many identical stateless instances. This module is the logic that
sits in front of them. Everything is plain JDK: time comes from an injected `Clock`, replication progress is a number
the test sets, and the "network" is a method call, so every test is deterministic.

## Concepts verified

- Round robin, **smooth** weighted round robin, least-connections and key-affinity (rendezvous hashing) balancing.
- Unhealthy backends receive no traffic; with none left the balancer fails loudly instead of guessing.
- Autoscaling: `desired = ceil(current * metric / target)`, min/max bounds, fast scale-up, slow scale-down, no flapping.
- Read replicas lag; read-your-writes is honoured with a log-position token instead of sending all reads to the primary.
- A bounded queue absorbs a spike and drains at a fixed rate; sustained overload is *not* fixed by a queue.
- Replica count = ceil(peak / (per-instance throughput x target utilisation)) + N+1 spare.

## What you build

| Class | Concept it proves |
|---|---|
| `Backend` | An instance with health and in-flight connection count, the facts every strategy needs. |
| `RoundRobinBalancer` | Simplest fair strategy; skips unhealthy nodes. |
| `WeightedRoundRobinBalancer` | Smooth WRR: 5:1:1 yields `a a b a c a a`, not a burst of five. |
| `LeastConnectionsBalancer` | Reacts to real load; a slow node stops receiving traffic. |
| `IpHashBalancer` | Sticky by key via rendezvous hashing; a failed node moves only its own keys. |
| `AutoscalerPolicy` | HPA formula, tolerance band, stabilisation window (fake clock). |
| `ReadWriteRouter` | Writes to primary, reads to caught-up replicas, read-your-writes via LSN-style token. |
| `LoadLevelingQueue` | Spike absorbed by a queue, drained at a fixed rate, bounded for back-pressure. |
| `CapacityPlanner` | Headroom + N+1 replica sizing and post-failure utilisation. |

## Run it

```bash
cd tradewind
mvn -f ch08-scaling-strategies/pom.xml test
```

Expected: `Tests run: 28, Failures: 0` and `BUILD SUCCESS`. No Docker, no network, no sleeps.

## Exercises (change the code, watch a test go red, then green)

1. **Naive weighted RR.** Replace `WeightedRoundRobinBalancer` with a version that emits each backend `weight` times in
   a row. Which test fails (`smoothWeightedRoundRobinInterleavesInsteadOfBursting`) and which still passes
   (the 1000-request distribution test)? What does that tell you about testing the ratio only?
2. **Remove the stabilisation window.** In `AutoscalerPolicy.evaluate` return `desired` directly on the scale-down path.
   Which tests go red? Reproduce the flapping scenario by hand and count how many replica changes occur in 4 minutes.
3. **Time-based read-your-writes.** Change `ReadWriteRouter.read` to "use the primary for 5 seconds after a write"
   with a `Clock`. Add a test where replication lag is 8 seconds. Show that the token version is correct and the
   time-based one is not.
4. **Size Tradewind.** Peak 12,000 QPS on the quote API, 800 QPS per instance from a load test, 65% target utilisation,
   one spare. How many replicas? What is the utilisation of the survivors after one instance dies? Add the test.

## Where this connects later

Chapter 9 shards the data tier behind these services; The caching chapter removes read load before it needs replicas;
The resilience chapters add timeouts, retries and circuit breakers to the same traffic layer; and the capstone wires
the autoscaler's metric to real observability data.
