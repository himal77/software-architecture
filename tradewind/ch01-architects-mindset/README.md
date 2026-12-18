# Chapter 1 Project — Domain Vocabulary, Capacity Maths and ADRs

**Platform feature:** the foundation of *Tradewind* — the money/order vocabulary every later chapter uses.
**Concepts verified:** back-of-envelope estimation, making invalid states unrepresentable, Architecture Decision Records.

## What you build

| Class | Concept it proves |
|---|---|
| `Money` | Never use `double` for money. `BigDecimal` + currency, normalised scale. |
| `Order` | An order that violates the rules cannot exist, so no downstream code re-validates. |
| `CapacityEstimator` | The Day 2 estimation step as code: DAU -> QPS -> peak -> storage -> bandwidth. |
| `Adr` | An ADR must record rejected alternatives and consequences; lifecycle PROPOSED -> ACCEPTED -> SUPERSEDED is enforced. |

## Run it

```bash
cd tradewind
mvn -pl ch01-architects-mindset test
```

Expected: `Tests run: 13, Failures: 0` and `BUILD SUCCESS`. The module has no dependencies besides JUnit and
AssertJ, needs no Docker and no network at run time.

## Exercises (change the code, watch a test go red, then green)

1. **Tradewind sizing.** Add a test that sizes Tradewind: 2 million DAU, 40 requests/user/day (quote refreshes
   dominate), 200:1 read:write, 300 B per write, 7 years retention, peak factor 8. What is the peak QPS? Which
   number would make you reach for a cache first?
2. **Critical vs non-critical path.** Using `Adr`, write an ADR that decides why order placement must be
   synchronous but the "order placed" e-mail may not be. List at least two rejected alternatives.
3. **Break an invariant on purpose.** Remove the `quantity <= 0` check from `Order`. Which test fails? Add the
   missing test for `SELL` with a negative limit price and see whether the constructor still protects you.
4. **Currency.** `Money` hard-codes scale 2. Bitcoin needs 8 decimal places. Write the ADR that decides how
   to handle per-currency scale, listing at least two alternatives.

## Where this connects later

`Money` and `Order` are copied into later chapter modules, so each chapter stays independently testable; the
capstone (Chapter 16) wires every chapter's component together.
