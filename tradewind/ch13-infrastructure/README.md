# Chapter 13 Project — Packaging and Running Tradewind Services

**Platform feature:** how a Tradewind service is built into an image, described to Kubernetes, health-checked, configured, shut down and released.
**Concepts verified:** containers, Kubernetes primitives, probes, resource requests/limits, rolling deploys, twelve-factor config and secrets, graceful shutdown, policy-as-code, canary analysis.

## What you build

| Artifact | Concept it proves |
|---|---|
| `Dockerfile` | Multi-stage build, pinned base tags, non-root numeric UID, exec-form `ENTRYPOINT` so the JVM receives SIGTERM. |
| `src/main/k8s/*.yaml` | Deployment (3 probes, requests/limits, hardened `securityContext`, topology spread, `maxUnavailable: 0`), PodDisruptionBudget, HorizontalPodAutoscaler, ConfigMap, NetworkPolicy. |
| `ManifestLinter` | Production rules enforced by code (snakeyaml). Runs against the shipped manifests (zero violations) and against bad manifests in `src/test/resources/bad` (each rule fires). |
| `HealthEndpoint` | Liveness (process broken -> restart) vs readiness (no traffic, no restart) vs startup; dependencies belong in readiness only. |
| `GracefulShutdown` | SIGTERM sequence: readiness false, keep accepting during the drain delay, stop, wait for in-flight work until a deadline. Injected clock and sleeper. |
| `TwelveFactorConfig` | Config from the environment, typed defaults, all problems reported at once at boot, secrets masked and never echoed. |
| `CanaryAnalyzer` | PROMOTE / ROLLBACK / WAIT from baseline vs canary error rates, with minimum sample size and noise tolerance. |

## Run it

```bash
cd tradewind
mvn -f ch13-infrastructure/pom.xml test
```

Expected: `Tests run: 31, Failures: 0` and `BUILD SUCCESS`. Needs no Docker and no cluster; the only dependency beyond JUnit/AssertJ is snakeyaml 2.3.

## Exercises (change the code, watch a test go red, then green)

1. **Slip a `latest` in.** Change the image in `src/main/k8s/deployment.yaml` to `:latest`. `shippedManifestsHaveZeroViolations` goes red and names the container. Revert it.
2. **Add a rule.** Require `app.kubernetes.io/name` label on every Deployment: add a `Rule`, a bad manifest in `src/test/resources/bad`, and a row in the parameterized test. Watch it go red before you implement the rule.
3. **Liveness mistake.** Make `HealthEndpoint.isLive()` also check dependencies. Which test fails and why is that design dangerous when the database has a 5 minute outage?
4. **Grace period arithmetic.** The Deployment has `terminationGracePeriodSeconds: 45`. With a 10 s drain delay and 30 s in-flight wait, how much margin is left? Change `GracefulShutdown`'s wait to 50 s in a test and show the scenario in which Kubernetes would SIGKILL first.

## Where this connects later

Chapter 12's metrics and SLOs decide when a canary is healthy; `CanaryAnalyzer` is the code form of that decision. The capstone (Chapter 16) packages every service with this Dockerfile and manifest set.
