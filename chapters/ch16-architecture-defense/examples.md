# Chapter 16 — Worked Examples

Everything here exists, with tests, in the capstone project (`tradewind/ch16-architecture-defense`).

## Example 1 — One request, five boundaries, one place that translates

```java
return handle("submit", traceparent, trace -> {
    Principal p = authenticate(authorization);                 // ch14: forged tokens die here
    authorize(policy.canPlaceOrder(p, req.accountId()));       // ch14: scope AND ownership
    String scopedKey = p.userId() + ":" + idempotencyKey;      // ch02: keys are per user
    return idempotency.execute(scopedKey, fingerprint, () -> place(domain, req, trace));
});                                                             // ch03 + ch15 inside place(); ch12 in handle()
```

The facade has no business rule of its own. Each rule lives in the chapter that owns it, and `handle` is the one place
where every exception becomes a stable `Reason` plus a trace id. Test: `forgedAlgNoneTokenIsRejectedBeforeAnythingElseHappens`
asserts that the engine, the idempotency store and the order store were never touched.

**Lesson:** an architecture is mostly boundaries. Wire-up code should be boring and short.

## Example 2 — A fitness function is an ADR the build enforces

```java
@ArchTest
static final ArchRule chaptersNeverDependOnTheCapstone = noClasses()
        .that().resideInAnyPackage(ALL_CHAPTERS)
        .should().dependOnClassesThat().resideInAPackage("com.tradewind.ch16..");
```

A rule in a wiki erodes the first time someone is in a hurry. The same rule as a test fails the pull request.
`RepositoryFitnessTest` does the same for the independence rule by reading every `pom.xml`.
Write fitness functions for rules that are cheap to check and costly to violate: dependency direction, forbidden
libraries, no `System.out`, no chapter types in a public API.

## Example 3 — Defending a decision with the ADR template

> **Why PostgreSQL and not Cassandra for the ledger?**
> Context: transfers touch several wallets and must be all-or-nothing; peak writes are a few hundred per second.
> Rejected: Cassandra, because cross-wallet atomicity would need a saga for every money move; MongoDB, because the
> invariants are naturally constraints and joins. Downside accepted: one primary is a vertical-scaling ceiling.
> Revisit when: sustained primary write load exceeds about 60% of tested capacity.

The pattern: state the context, name what lost and why, **volunteer the downside**, and give the trigger that would
change your mind. A defence that cannot name its own downside is not credible. See `AdrCatalog`.

## Example 4 — "Why not Kafka? Why not microservices yet? What breaks first at 100x?"

Numbers for Tradewind today: 2 million daily users, about 40 requests per user per day, of which roughly 1 in 200 is
a write.

```
requests/day   = 2,000,000 x 40            = 80,000,000
average QPS    = 80,000,000 / 86,400       = ~925
peak QPS (x8)                              = ~7,400   (reads, mostly cached quotes)
writes/day     = 80,000,000 / 200          = 400,000  -> ~4.6/s average, ~37/s peak
```

**Why not Kafka on the order path?** 37 writes per second is a rounding error for one Postgres primary (thousands
per second). Kafka would add a broker cluster, partition design, consumer lag and a second source of truth, to solve
a throughput problem we do not have. We already get reliable events from the transactional outbox (ADR 2). Revisit
when several independent consumers need the same event stream, or outbox polling lag breaches its SLO.

**Why not microservices yet?** The slice crosses auth, idempotency, matching and metrics in about one millisecond
in-process. Splitting adds a network hop per boundary (about 1 ms each plus failure modes: timeouts, partial failure,
retries), and the team of one squad would pay the operational cost of N deployables. The modules already have
one-directional dependencies and an `EngineGateway` seam, so extraction is a cheap, later decision. Revisit when
teams block each other's releases or one component needs a different scaling profile.

**What breaks first at 100x** (about 460 writes/s on average, 3,700 at peak, and 740k peak read QPS):

1. Read QPS first: 740k/s of quote reads cannot hit the database, so the quote cache (ch06) and read replicas take it
   on; the hit ratio becomes the critical number (at 99% the origin still sees 7.4k/s).
2. Then the Postgres primary: about 3,700 peak writes/s with indexes and constraints is near a single node's limit, so shard
   by account with consistent hashing (ADR 7).
3. A hot symbol on the matching engine: one core handles hundreds of thousands of commands per second, so the
   engine is not first; the hot-symbol queue depth is the thing to watch (ADR 3).

**Lesson:** a defence is arithmetic plus a revisit trigger, never an adjective.

## Example 5 — Failure-mode review: write the incident before it happens

| Failure | Blast radius | Detection | Mitigation |
|---|---|---|---|
| Engine down | no new fills | breaker-open / DEGRADED rejections | breaker fails fast; replay input log |
| Client retries after timeout | double fill | replay counter | Idempotency-Key replays first result |
| User A reads user B's order | data leak | FORBIDDEN rejections | scope + ownership on every object |

`FailureModeReview` holds 13 rows and a test checks that each mitigation points at a real chapter. Test
`failingEngineOpensTheBreakerAndThePlatformAnswersDegradedInsteadOfHanging` proves the first row: after three failing
requests the fourth answers `DEGRADED` without calling the engine, and the same Idempotency-Key succeeds after recovery.

## Example 6 — Evolutionary architecture: change is cheap where you left a seam

`EngineGateway` is an interface returning chapter-15 events; `LocalEngineGateway` implements it in process. Moving the
engine behind gRPC changes one class, and the resilience stack, trace propagation (the `traceparent` argument) and
metrics are already in place. The fitness functions guarantee the rest of the system cannot have quietly grown a
dependency on the local implementation. Architecture that evolves is architecture whose important rules are executable.
