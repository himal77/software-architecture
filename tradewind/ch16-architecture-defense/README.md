# Chapter 16 Project — The Defended Slice: Wiring, Fitness Functions, ADRs and Failure Review

**Platform feature:** one working Tradewind slice (authenticate, authorize, submit once, match, observe) plus the
machinery that keeps its design honest.
**Concepts verified:** defending every choice, trade-off analysis, ADRs as data, architecture fitness functions,
failure-mode review, evolutionary architecture.

Unlike chapters 1-15, this module is the capstone and is the **only** one allowed to depend on other chapter modules
(2, 3, 12, 14, 15). A fitness test enforces that rule for everyone else.

## What you build

| Class | Concept it proves |
|---|---|
| `TradewindPlatform` | The facade: JWT (ch14) -> scope + ownership (ch14) -> idempotent submit (ch02) -> engine behind the resilience stack (ch03 -> ch15) -> metrics and trace (ch12). Wires and translates, owns no business rules. |
| `EngineGateway` / `LocalEngineGateway` | The seam where a network call would sit. Per-symbol single writer plus an input log that can rebuild the book by replay. |
| `governance.AdrCatalog` | Eight ADRs as data: rejected alternatives with reasons, downsides, implementing module, revisit trigger, Markdown rendering. |
| `governance.FailureModeReview` | Thirteen failure modes: blast radius, detection, mitigation and the chapter that implements it. |
| `ArchitectureFitnessTest` (ArchUnit) | Chapters never depend on the capstone; the capstone uses only approved chapters; governance is pure data; no chapter types in the facade API; no `System.out`. |
| `RepositoryFitnessTest` | Chapter POMs stay independent; the forbidden brand name appears in no source file. |
| `PlatformScenarioTest` | End-to-end proofs: happy path, retry without double fill, IDOR, `alg=none`, circuit breaker opening, metrics and one trace id. |

## Run it

```bash
cd tradewind
mvn -pl ch16-architecture-defense -am test
```

Expected: `Tests run: 30, Failures: 0` for this module and `BUILD SUCCESS`. Deterministic: injected clock, no sleeps.
ArchUnit (`archunit-junit5` 1.4.1) is downloaded from Maven Central the first time.

## Exercises

1. **Break a fitness function on purpose.** Add `import com.tradewind.ch02.Money;` to a class in
   `com.tradewind.ch12` (and the dependency to its POM). Which two tests go red? Revert, then explain why a failing
   build beats a code-review comment.
2. **Write ADR 9.** Decide whether a read-through quote cache (ch06) belongs in the facade. Give two rejected
   alternatives, a real downside and a revisit trigger; the `GovernanceTest` rules must pass.
3. **Find the flaw.** The facade records an order in the accept store before calling the engine, so a degraded engine
   leaves accepted-but-unmatched orders. Design the recovery sweep (hint: ch02 outbox + ch11 lease) and add a row
   to `FailureModeReview`.
4. **Answer "what breaks first at 100x".** Using the numbers from Example 4 in `examples.md`, change
   `LocalEngineGateway` to shard by symbol across N books and say what the limit becomes.

## Where this connects later

This is the end of the book. Every real system you design next gets the same three artefacts: an ADR for each
expensive-to-reverse choice, a failure-mode table, and fitness functions that make the important rules executable.
