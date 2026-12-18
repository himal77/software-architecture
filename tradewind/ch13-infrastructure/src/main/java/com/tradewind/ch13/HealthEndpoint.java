package com.tradewind.ch13;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;

/**
 * The three Kubernetes probes answer three different questions, and mixing them up causes outages:
 *  - startup:   has the process finished booting? (holds off liveness during slow starts)
 *  - liveness:  is the process itself broken beyond repair? Failing means RESTART. It must NOT check dependencies:
 *               if the database is down, restarting every pod fixes nothing and turns an outage into a restart storm.
 *  - readiness: should this pod receive traffic right now? Failing means REMOVE FROM LOAD BALANCER (no restart).
 *               Checks dependencies and the shutdown flag.
 */
public final class HealthEndpoint {
    public record Response(int status, String body) {}

    private volatile boolean started;
    private volatile boolean shuttingDown;
    private volatile boolean broken;
    private final Map<String, BooleanSupplier> dependencies = new ConcurrentHashMap<>();

    public void markStarted() { started = true; }
    public void beginShutdown() { shuttingDown = true; }
    /** For unrecoverable internal states (deadlock detected, corrupted cache). */
    public void markBroken() { broken = true; }
    public void registerDependency(String name, BooleanSupplier check) { dependencies.put(name, check); }

    public boolean isStarted() { return started; }
    // Still alive while shutting down: killing a pod that is draining would drop the very requests we are protecting.
    public boolean isLive() { return !broken; }

    public boolean isReady() { return started && !shuttingDown && failingDependencies().isEmpty(); }

    private Map<String, Boolean> failingDependencies() {
        Map<String, Boolean> failing = new LinkedHashMap<>();
        dependencies.forEach((n, c) -> {
            boolean ok;
            try { ok = c.getAsBoolean(); } catch (RuntimeException e) { ok = false; } // a throwing check means "not ok"
            if (!ok) failing.put(n, false);
        });
        return failing;
    }

    public Response handle(String path) {
        return switch (path) {
            case "/startupz" -> respond(started, started ? "started" : "starting");
            case "/livez" -> respond(isLive(), isLive() ? "alive" : "broken");
            case "/readyz" -> {
                if (!started) yield respond(false, "starting");
                if (shuttingDown) yield respond(false, "shutting down");
                var failing = failingDependencies();
                yield failing.isEmpty() ? respond(true, "ready") : respond(false, "dependencies down: " + failing.keySet());
            }
            default -> new Response(404, "not found");
        };
    }

    private static Response respond(boolean ok, String body) { return new Response(ok ? 200 : 503, body); }
}
