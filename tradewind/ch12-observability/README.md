# Chapter 12 Project — Tradewind Observability Kit

**Platform feature:** the observability kit every Tradewind service embeds: metrics, structured logs, trace propagation and SLO alerting.
**Concepts verified:** the three pillars (metrics, logs, traces), histograms and percentile estimation, label cardinality, correlation IDs, W3C trace context propagation, SLIs/SLOs/error budgets, multi-window multi-burn-rate alerting.

## What you build

| Class | Concept it proves |
|---|---|
| `Counter`, `Gauge` | A counter only goes up (so `rate()` and restart detection work); a gauge is a point-in-time value. |
| `Histogram` | Fixed buckets give constant memory, aggregatable data and percentile estimates whose error is bounded by bucket width. Averages hide the tail. |
| `MetricsRegistry` | Cardinality guard: every label combination is a time series, so unbounded labels (`user_id`) are refused and per-metric series are capped. |
| `PrometheusExporter` | The text exposition format: `# HELP`/`# TYPE`, escaped label values, cumulative `_bucket{le=...}`, `_sum`, `_count`. |
| `CorrelationContext` | Request context carried implicitly and restored on scope exit, so ids neither need threading through signatures nor leak between requests. |
| `StructuredLogger` | One JSON object per line, correlation id added automatically, secrets redacted by the logger itself. |
| `TraceContext` | W3C `traceparent` parse/format; a child keeps the trace id and gets a new span id; malformed input never breaks a request. |
| `SimulatedService` | Context propagation across a gateway -> wallet -> ledger chain: same trace id, parent/child span links, same correlation id in every log line. |
| `SloCalculator` | SLI from good/total events, error budget remaining, burn rate, budget consumed per window. |
| `BurnRateAlert` | SRE-workbook multi-window rules: page only when both the long and the short window burn fast; slow burns open tickets. |

## Run it

```bash
cd tradewind
mvn -f ch12-observability/pom.xml test
```

Expected: `Tests run: 27, Failures: 0` and `BUILD SUCCESS`. No network, no sleeps, randomness seeded, time injected.

## Exercises (change the code, watch a test go red, then green)

1. **Break the tail.** In `Histogram.percentile`, return the bucket's upper bound instead of interpolating. Which tests fail? Then add a test showing how a coarse bucket layout (`10, 1000`) makes p95 misleading and pick better buckets.
2. **Remove the short window.** In `BurnRateAlert.firing`, ignore `shortWindow`. `fastBurnPagesOnlyWhenBothWindowsAgree` goes red. Explain in one sentence what real-world annoyance that test protects against.
3. **Leak a context.** Make `CorrelationContext.open`'s scope do nothing on close. Which test catches the leak into the following log line? Why is this worse on a thread pool than in a unit test?
4. **A 99.95% SLO.** Construct `new SloCalculator(0.9995)` and compute the allowed downtime for 30 days and the burn rate of a 1% error ratio. Write the test first, then decide whether the default 14.4 / 6 / 1 thresholds still make sense (they are expressed in burn rate, so they do).

## Where this connects later

Chapter 13 gives these services probes and graceful shutdown; the SLO and burn-rate maths feed the release gates (canary analysis) and the capstone (Chapter 16) wires the registry, logger and trace propagation into every Tradewind service.
