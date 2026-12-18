# Chapter 3 Project — The Resilience Toolkit

**Platform feature:** the resilience toolkit every Tradewind service uses when it calls another service: it keeps one
slow or dead dependency from taking the platform down.
**Concepts verified:** circuit breaker state machine, exponential backoff with full jitter, retry budgets (retry-storm
prevention), token-bucket and sliding-window rate limiting, bulkheads, deadline propagation, back-pressure, and the
order in which these are composed.

## What you build

| Class | Concept it proves |
|---|---|
| `CircuitBreaker` | CLOSED -> OPEN after N consecutive failures, HALF_OPEN after the wait, a single probe, business errors do not trip it. |
| `RetryPolicy` | Backoff ceiling doubles and is capped; full jitter keeps each delay inside its window; only retryable errors are retried; stops when the deadline cannot be met. |
| `RetryBudget` | Retries limited to a percentage of traffic, so a mass failure cannot multiply load by the attempt count. |
| `TokenBucketRateLimiter` | Burst up to capacity, sustained rate equals refill rate, no banking beyond capacity. |
| `SlidingWindowRateLimiter` | Exact limit per window, no boundary double-burst that a fixed window allows. |
| `Bulkhead` | Concurrency cap per dependency; the (max+1)th concurrent call is rejected, permits are always released. |
| `Deadline` | The time left shrinks across hops; expired work fails fast. |
| `ResilientCall` | The composition order: bulkhead, rate limiter, circuit breaker, retry, timeout, and why. |
| `BackpressureQueue` | A bounded hand-off tells a fast producer to slow down instead of exhausting memory. |
| `Exceptions`, `Sleeper` | The failure taxonomy that drives every policy, and the seam that keeps tests free of sleeps. |

## Run it

```bash
cd tradewind
mvn -f ch03-networking-resilience/pom.xml test
```

Expected: `Tests run: 33, Failures: 0` and `BUILD SUCCESS`. Plain JDK plus JUnit and AssertJ; no network. A `FakeClock`
replaces real time, a recording `Sleeper` replaces `Thread.sleep`, and the bulkhead test uses latches.

## Exercises (change the code, watch a test go red, then green)

1. **Probe stampede.** In `CircuitBreaker.acquirePermission`, remove the `probeInFlight` check so that every caller
   may probe in HALF_OPEN. Which test fails, and what would happen to a barely-recovered wallet service?
2. **Equal jitter.** Change `RetryPolicy.delayFor` to `ceiling/2 + random * ceiling/2`. Does
   `everyActualDelayStaysInsideItsFullJitterWindow` still pass? Which part of its last assertion now fails, and what
   does that tell you about the difference between full and equal jitter?
3. **Reorder the stack.** In `ResilientCall.call`, wrap the breaker around the bulkhead instead of the other way
   round (or put retry outside the breaker). Which test in `ResilientCallTest` goes red, and what real-world
   behaviour does it protect?
4. **Raise the budget.** Change the budget in `retryBudgetPreventsARetryStorm` from 10 to 100 percent. Predict the new
   number of downstream calls before running the test, then adjust the assertion.

## Where this connects later

Chapter 2's idempotency keys are what make `RetryPolicy` safe for `POST`. Chapter 4 puts the rate limiter in the API
gateway; later chapters on observability add metrics for breaker state and bulkhead saturation, and the capstone
(Chapter 16) wraps every service-to-service call in `ResilientCall`.
