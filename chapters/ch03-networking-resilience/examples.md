# Chapter 3 — Worked Examples

Everything here also exists, with tests, in the chapter project (`tradewind/ch03-networking-resilience`).

## Example 1 — A circuit breaker you can watch with a fake clock

```java
var clock = new FakeClock();
var breaker = new CircuitBreaker("wallet", 3, Duration.ofSeconds(30), clock, ResilientCall.DOWNSTREAM_FAILURE);

// three consecutive TransientExceptions -> state() == OPEN
breaker.call(() -> "x");                  // throws CircuitOpenException; the downstream is NOT called

clock.advance(Duration.ofSeconds(30));
breaker.state();                          // HALF_OPEN
breaker.call(() -> "pong");               // the single probe succeeds -> CLOSED
```

Three decisions are in the code and each has a test: a *success* resets the consecutive-failure count; HALF_OPEN admits exactly
one probe (a second caller gets `CircuitOpenException`); and business rejections such as "insufficient funds" do not count,
because they prove the wallet is alive.

**Lesson.** A breaker is a small state machine whose only inputs are outcomes and time, so inject the clock and the whole
thing is testable in microseconds. Opening protects the *callers* (fail in a millisecond instead of hanging on a timeout) and
gives the *dependency* room to recover. Letting a whole backlog probe at once would knock it over again.

## Example 2 — Backoff with full jitter

```java
// base 100 ms, cap 500 ms
policy.backoffCeiling(1)  // 100 ms
policy.backoffCeiling(2)  // 200 ms
policy.backoffCeiling(3)  // 400 ms
policy.backoffCeiling(4)  // 500 ms (800 would exceed the cap)
// actual delay = random() * ceiling, anywhere in [0, ceiling]
```

The test pins `Random` to 0.0, 0.25 and 0.999 and checks every recorded sleep stays within its window. With `0.0` the delay really
is zero.

**Lesson.** Exponential backoff alone keeps 10,000 failed clients in lock-step: they all return after 100 ms, then 200 ms, in waves.
*Full* jitter spreads each retry over the whole window, so the retries arrive as a smooth stream. The cap keeps a long outage from
growing waits into minutes. Retry only what is transient (`TransientException`, timeouts); an "insufficient funds" answer will not change
on attempt two, and an open circuit must never be retried, since that defeats the breaker.

## Example 3 — The retry storm, and the budget that stops it

100 callers hit a dependency that is down, each allowed 4 attempts:

```java
policy(4, ..., null).execute(...)                        // 400 downstream calls: 4x load on a dead service
policy(4, ..., new RetryBudget(10, 5)).execute(...)      // 100 first attempts + at most 10 retries
```

`RetryBudget` earns 10% of a retry per request and spends one whole retry per retry attempt. Integer units are used so that ten
requests equal exactly one retry (ten doubles of 0.1 do not add to 1.0).

**Lesson.** "Max 3 attempts" is a per-call rule, but the failure is a *fleet* phenomenon. When a dependency degrades, every caller's
retries add to the load exactly when it can least afford it, and a partial outage becomes a total one. A budget makes the extra load a
fixed fraction of normal traffic, however many calls fail. Retry and circuit breaker answer different questions: retry covers
milliseconds-long blips, the breaker covers minutes-long outages.

## Example 4 — Two rate limiters, two personalities

```java
var bucket = new TokenBucketRateLimiter(5, 2, clock);   // burst 5, sustained 2 per second
// 20 immediate attempts -> 5 admitted
clock.advance(Duration.ofMillis(500));                  // +1 token
// -> exactly 1 more admitted

var window = new SlidingWindowRateLimiter(3, Duration.ofSeconds(10), clock);
// 3 requests at t=9 s, then again at t=11 s -> 0 admitted (a fixed window would allow 3 more)
```

**Lesson.** Pick the algorithm for the behaviour you want. Token bucket allows a bounded burst and enforces an average rate, which is
friendly to humans who tap a button repeatedly (Stripe, AWS). The sliding window log is exact, with no boundary double-burst, but costs
memory per client, which is why gateways at scale use the sliding-window *counter* approximation. Reject with 429 and
`Retry-After`; a rejected request must not extend the penalty. All state lives in the gateway/Redis, and rate limiting protects you
from outside callers, whereas back-pressure protects services from each other.

## Example 5 — A bulkhead proven with latches, not sleeps

```java
Bulkhead notifications = new Bulkhead("notifications", 2);
// two threads enter and block on a latch  -> bothInside.await()
notifications.execute(() -> "third");          // BulkheadFullException, immediately
release.countDown();                           // one finishes -> permits come back
notifications.execute(() -> "after");          // works again
```

**Lesson.** Without compartments, an 8-second notification service eats the whole shared pool and takes the trade engine with it, the
cascading failure the Day 13 notes describe. With a per-dependency limit the damage is capped at that dependency's own permits. Reject
rather than queue: a queue in front of a slow service converts slowness into memory exhaustion. And release the permit in `finally`, or a
single exception permanently shrinks the compartment. The test coordinates threads with latches so it is deterministic; "sleep 100 ms and
hope" is how flaky concurrency tests are born.

## Example 6 — The order of the stack, and a deadline that shrinks

```
Bulkhead -> RateLimiter -> CircuitBreaker -> Retry -> Timeout -> remote call
```

```java
Deadline deadline = Deadline.after(clock, Duration.ofMillis(1000));
deadline.timeoutFor(Duration.ofMillis(800));    // 800 ms (hop 1)
clock.advance(Duration.ofMillis(700));
deadline.timeoutFor(Duration.ofMillis(800));    // 300 ms (hop 2): only what the user still has
```

The composed test shows the payoff: a one-off blip is absorbed by retry and the breaker never sees it; after three persistent failures the
breaker opens and the next call fails with `CircuitOpenException` having made **zero** downstream calls and **zero** backoff sleeps; rate-limited
and bulkhead-rejected calls never count as downstream failures.

**Lesson.** Order is a design decision with consequences. The bulkhead is outermost so a retry loop cannot hold a permit through its sleeps.
The breaker is *outside* retry, so it counts logical outcomes and an open breaker skips the retry loop entirely (the cost is that individual
retries are invisible to it, hence the retry budget). The timeout is innermost and is per attempt, capped by the propagated deadline, so
three layers with fixed 5 s timeouts cannot silently add up to a 15 s wait nobody is waiting for.
