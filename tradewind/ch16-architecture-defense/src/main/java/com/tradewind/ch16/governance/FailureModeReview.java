package com.tradewind.ch16.governance;

import java.util.List;

/**
 * A table-driven failure-mode review of the order slice. "What happens when X dies" is a question you answer
 * BEFORE the incident: each row names the blast radius, how we find out, and the chapter whose code mitigates it.
 */
public final class FailureModeReview {

    public record Row(String component, String failure, String blastRadius, String detection,
                      String mitigation, String mitigationModule) { }

    private static final List<Row> ROWS = List.of(
            new Row("Matching engine", "Process crashes or stops responding",
                    "No new fills on the affected symbols; accepted orders wait",
                    "Breaker-open counter and rejection rate{reason=DEGRADED} burn the order SLO",
                    "Circuit breaker fails fast with a clear degraded error; the book is rebuilt by replaying the input log",
                    "ch15-classic-designs"),
            new Row("Engine dependency", "Slow responses (not down)",
                    "Request threads pile up and every endpoint slows",
                    "p99 of tradewind_request_duration_ms and bulkhead saturation",
                    "Per-attempt timeouts bounded by one request deadline, plus a bulkhead around the engine",
                    "ch03-networking-resilience"),
            new Row("Client / mobile network", "Request times out after the server already accepted the order",
                    "One user could be double-filled by their own retry",
                    "Replay counter on the idempotency store; duplicate-order alerts",
                    "Idempotency-Key replays the first result; a reused key with another payload is rejected",
                    "ch02-distributed-systems"),
            new Row("Database to broker", "Crash between committing the order and publishing the event",
                    "Downstream (notifications, ledger projections) never hear of the order",
                    "Outbox age gauge: oldest unpublished row",
                    "Transactional outbox plus an at-least-once relay; consumers deduplicate",
                    "ch02-distributed-systems"),
            new Row("Auth tokens", "Forged, expired or alg=none token presented",
                    "Impersonation of any user if accepted",
                    "Spike in rejections{reason=UNAUTHENTICATED}; audit log",
                    "Algorithm pinned to HS256, signature, expiry, issuer and audience checked before any other work",
                    "ch14-security"),
            new Row("Authorization", "User attempts to read or cancel another user's order (IDOR)",
                    "Data leak or unauthorised cancellation",
                    "Rejections{reason=FORBIDDEN} per user, audit log",
                    "Scope check plus ownership check on every object access, not only at the edge",
                    "ch14-security"),
            new Row("Primary database", "Primary fails over",
                    "Writes unavailable for the failover window; reads on replicas stay up",
                    "Connection errors, replication lag, health endpoint",
                    "Graceful degradation (read-only mode), retries with budget, tested RPO/RTO targets",
                    "ch11-fault-tolerance"),
            new Row("Retry layer", "Downstream is struggling and every client retries",
                    "Retry storm turns a brownout into an outage",
                    "Ratio of retries to first attempts",
                    "Jittered exponential backoff with a retry budget and a deadline",
                    "ch03-networking-resilience"),
            new Row("Metrics pipeline", "A label such as user id explodes metric cardinality",
                    "Monitoring itself falls over exactly during an incident",
                    "Series count per metric",
                    "The registry refuses unbounded labels and caps series per metric; ids go to logs and traces",
                    "ch12-observability"),
            new Row("Quote reads", "Hot symbol gets a cache stampede when its quote expires",
                    "Database or pricing service overload on a hot key",
                    "Cache miss ratio and origin QPS",
                    "Single-flight cache-aside with TTL jitter and a bounded cache",
                    "ch06-caching"),
            new Row("Stream consumers", "Poison message blocks a partition",
                    "Everything behind it on that partition is delayed",
                    "Consumer lag per partition",
                    "Bounded retries then a dead-letter queue, with idempotent processing",
                    "ch07-streaming-pipelines"),
            new Row("Deployments", "Bad release reaches all users at once",
                    "Whole platform regresses",
                    "Canary vs baseline error rate and latency comparison",
                    "Canary analysis gates promotion; graceful shutdown drains in-flight requests",
                    "ch13-infrastructure"),
            new Row("Hot shard", "One account or symbol receives a disproportionate share of traffic",
                    "That shard saturates while the others sit idle",
                    "Per-shard QPS skew",
                    "Hot-key detection and key splitting; consistent hashing keeps resharding cheap",
                    "ch09-partitioning-sharding"));

    private FailureModeReview() { }

    public static List<Row> rows() {
        return ROWS;
    }

    public static String renderMarkdown() {
        StringBuilder sb = new StringBuilder("| Component | Failure | Blast radius | Detection | Mitigation | Chapter |\n");
        sb.append("|---|---|---|---|---|---|\n");
        for (Row r : ROWS) {
            sb.append("| ").append(r.component()).append(" | ").append(r.failure()).append(" | ")
                    .append(r.blastRadius()).append(" | ").append(r.detection()).append(" | ")
                    .append(r.mitigation()).append(" | ").append(r.mitigationModule()).append(" |\n");
        }
        return sb.toString();
    }
}
