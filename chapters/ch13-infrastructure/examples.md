# Chapter 13 — Worked Examples

Everything here exists, with tests, in the chapter project (`tradewind/ch13-infrastructure`). No Docker or cluster is needed to run them.

## Example 1 — A production Dockerfile

```dockerfile
FROM maven:3.9.9-eclipse-temurin-21 AS build
COPY pom.xml .
RUN mvn -B -q dependency:go-offline        # cached until dependencies change
COPY src ./src
RUN mvn -B -q package -DskipTests

FROM eclipse-temurin:21.0.5_11-jre-jammy   # pinned tag, JRE only
RUN groupadd --system --gid 10001 tradewind && useradd --system --uid 10001 --gid tradewind ... tradewind
COPY --from=build --chown=10001:10001 /workspace/target/*.jar /app/app.jar
USER 10001:10001
ENTRYPOINT ["java", "-jar", "/app/app.jar"] # exec form: the JVM is PID 1 and gets SIGTERM
```

Four decisions, each with a reason: multi-stage so the compiler and sources never ship; a pinned tag so builds are
reproducible (and a digest for the strictest supply-chain control); a numeric non-root UID because Kubernetes'
`runAsNonRoot` can only verify numeric IDs; exec-form `ENTRYPOINT` because a shell wrapper swallows SIGTERM and the
app never gets to shut down gracefully.

**Lesson:** the image is the unit of deployment; make it small, reproducible, unprivileged and signal-aware.

## Example 2 — Three probes, three different questions

```yaml
startupProbe:   { httpGet: { path: /startupz, port: http }, periodSeconds: 5,  failureThreshold: 24 }  # up to 2 min to boot
livenessProbe:  { httpGet: { path: /livez,    port: http }, periodSeconds: 10, failureThreshold: 3 }
readinessProbe: { httpGet: { path: /readyz,   port: http }, periodSeconds: 5,  failureThreshold: 2 }
```

```java
h.registerDependency("db", () -> false);
h.handle("/readyz").status();   // 503: stop sending me traffic
h.handle("/livez").status();    // 200: do NOT restart me, restarting cannot fix the database
```

A failing liveness probe restarts the container; a failing readiness probe only removes the pod from the Service. If liveness
checked the database, a five minute database outage would restart every pod repeatedly (a restart storm) and add
cold-start load to the recovery. The startup probe holds liveness off while a slow JVM boots, so you do not need an
inflated `initialDelaySeconds`.

**Lesson:** liveness = "is this process wedged", readiness = "can it serve right now"; never put dependencies in liveness.

## Example 3 — Requests, limits and security context

```yaml
resources:
  requests: { cpu: 250m, memory: 512Mi }
  limits:   { memory: 512Mi }               # no CPU limit on purpose
securityContext:
  allowPrivilegeEscalation: false
  readOnlyRootFilesystem: true
  capabilities: { drop: ["ALL"] }
```

Requests are what the scheduler reserves and what the HPA's utilization percentage is measured against; limits are a
hard ceiling. Memory cannot be reclaimed, so exceeding the limit means an OOMKill, hence limit = request for memory.
CPU can be shared, and a CPU limit causes throttling even when the node is idle, so many teams set CPU requests only.
That is a judgement call, and `ManifestLinter` encodes it: it requires `requests.cpu`, `requests.memory` and `limits.memory`.
A read-only root filesystem (with an `emptyDir` for `/tmp`) means an attacker who gets code execution cannot drop tools onto disk.

**Lesson:** set requests from measured usage; treat memory and CPU differently; harden by default.

## Example 4 — Policy as code: the linter and its bad manifests

```java
// shipped manifests: zero violations
assertThat(ManifestLinter.lintDirectory(Path.of("src/main/k8s"))).isEmpty();

// deliberately bad manifest (image: .../orders-service:latest) -> exactly one rule fires
assertThat(rulesFiredBy("latest-tag")).containsExactly(Rule.IMAGE_TAG_NOT_PINNED);
```

Each rule has a bad manifest that proves it fires: no probes, `:latest`, untagged image, no limits, root, writable root filesystem,
privilege escalation, single replica, no topology spread. The helper adds the good PDB/HPA/NetworkPolicy so only the defect
under test can fire. A linter that is never shown a failing input is untested; this is the same "make the bad
case fail on purpose" discipline as a unit test. In a cluster the same rules would be enforced by an admission
controller (Kyverno, OPA Gatekeeper, Pod Security Standards); the linter gives the author feedback in CI first.

**Lesson:** turn review checklists into executable checks, and test the checks with negative examples.

## Example 5 — Graceful shutdown without dropped requests

```java
health.beginShutdown();            // 1. readiness -> 503, endpoints controller removes the pod
sleeper.sleep(drainDelay);         // 2. still ACCEPT requests: routing updates propagate asynchronously
accepting = false;                 // 3. now refuse new work
while (inFlight.get() > 0 && clock.instant().isBefore(deadline)) sleeper.sleep(pollInterval); // 4. wait, bounded
```

Kubernetes sends SIGTERM and removes the pod from endpoints at the same time, not one after the other. Load
balancers and meshes keep routing to the pod for a few seconds, so closing the listener at once produces connection
errors for those requests; the drain delay covers that gap (a `preStop` sleep is the alternative). The total must stay
below `terminationGracePeriodSeconds` (45 s in the Deployment: 10 s drain + 30 s wait leaves a 5 s margin), otherwise
the kubelet SIGKILLs. The tests inject a `Clock` and a `Sleeper`, so the 40 simulated seconds run instantly.

**Lesson:** deploys are only zero-downtime if shutdown cooperates; rolling update settings (`maxUnavailable: 0`) and graceful shutdown work as a pair.

## Example 6 — Twelve-factor config and canary decisions

```java
TwelveFactorConfig.from(Map.of("PORT", "abc"));
// ConfigException: DB_URL is required; DB_PASSWORD is required; PORT must be an integer
cfg.toString();   // TwelveFactorConfig[..., dbPassword=Secret[****], ...]
```

```java
var canary = new CanaryAnalyzer(1000, 1.5, 0.001);
canary.analyze(2_000, 10_000, 400, 2_000);  // both at ~20% (shared outage) -> PROMOTE
canary.analyze(50, 10_000, 60, 2_000);       // 3% vs 0.5% -> ROLLBACK
canary.analyze(10, 10_000, 0, 12);           // 12 requests prove nothing -> WAIT
```

Configuration comes from the environment so one image runs everywhere; the loader reports every problem at once and
never echoes a value, because the value might be a secret. The canary is judged against a baseline running at the same time,
which cancels shared noise such as a downstream outage that a fixed threshold would wrongly blame on the new version.
The minimum sample size avoids promoting on too little evidence; blue/green gives an instant switch-back at the cost
of double capacity, while a canary limits blast radius at the cost of slower rollout and the need for good metrics (Chapter 12).

**Lesson:** fail fast on bad config, keep secrets out of logs, and base release decisions on comparison with a live baseline plus enough data.
