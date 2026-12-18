package com.tradewind.ch16.governance;

import java.util.List;

/**
 * The Tradewind decision log as DATA, so it can be tested, rendered and checked against the code base.
 * An ADR here is only valid if it names what lost and why, admits a downside, and says when to revisit it.
 */
public final class AdrCatalog {

    public record Rejected(String option, String reason) {
        public Rejected {
            if (option == null || option.isBlank() || reason == null || reason.isBlank()) {
                throw new IllegalArgumentException("a rejected alternative needs an option and the reason it lost");
            }
        }
    }

    public record Adr(int number, String title, String context, String decision, List<Rejected> rejected,
                      List<String> consequences, List<String> downsides, String module, String revisitWhen) {
        public Adr {
            rejected = List.copyOf(rejected);
            consequences = List.copyOf(consequences);
            downsides = List.copyOf(downsides);
        }
    }

    private static final List<Adr> ALL = List.of(
            new Adr(1, "PostgreSQL is the system of record for the ledger",
                    "Wallet balances and trades must never be wrong or lost. Transfers touch several rows and must be "
                            + "all-or-nothing. Write volume is a few hundred TPS, nowhere near a single node's limit.",
                    "Use PostgreSQL with serializable-or-optimistic-locked transactions; balances change only inside "
                            + "a transaction that also writes the ledger entry.",
                    List.of(new Rejected("MongoDB", "multi-document transactions exist but the team's invariants (balance >= 0, "
                                    + "double-entry) are naturally expressed as constraints and joins"),
                            new Rejected("Cassandra/DynamoDB", "eventual consistency or per-partition atomicity cannot give "
                                    + "cross-wallet atomic transfers without building a saga for every money move"),
                            new Rejected("Event store only", "audit trail is excellent but every read needs a projection; "
                                    + "too much machinery for current volume")),
                    List.of("ACID transfers and constraints enforced by the database, not by every service",
                            "Mature tooling: backups, PITR, replicas"),
                    List.of("One primary is a vertical-scaling ceiling; sharding by account must come later",
                            "Failover is not instant, so the write path is briefly unavailable"),
                    "ch05-database-internals",
                    "sustained primary write load above ~60% of tested capacity, or the ledger exceeds ~2 TB"),

            new Adr(2, "Transactional outbox instead of dual writes",
                    "Accepting an order must also publish 'OrderAccepted'. Writing to the database and to a broker "
                            + "separately can lose the event or publish one for an order that rolled back.",
                    "Write the business row and the event row in ONE local transaction; a relay publishes the outbox "
                            + "at-least-once and consumers deduplicate.",
                    List.of(new Rejected("Dual write (DB then broker)", "a crash between the two writes silently loses or "
                                    + "invents events; there is no way to repair it later"),
                            new Rejected("Two-phase commit (XA)", "couples availability to the broker and the coordinator; "
                                    + "poor support and throughput"),
                            new Rejected("Change data capture only", "excellent, but adds Debezium/Kafka Connect to operate; "
                                    + "polling the outbox is enough at current volume")),
                    List.of("Events can never disagree with the data that produced them",
                            "The relay can be restarted or replayed freely"),
                    List.of("Delivery is at-least-once, so every consumer must be idempotent",
                            "Added publish latency (relay poll interval) and an outbox table that needs cleanup"),
                    "ch02-distributed-systems",
                    "outbox polling lag breaches its SLO, then move to CDC"),

            new Adr(3, "One single-writer matching engine per symbol",
                    "Price-time priority is a strict ordering problem: two threads matching one book need locks on "
                            + "the hottest data structure and still yield non-reproducible results.",
                    "Each symbol's book is mutated by exactly one thread fed from an ordered input log; the book is "
                            + "rebuilt by replaying that log.",
                    List.of(new Rejected("Multi-threaded matching with locks", "lock contention on the hot path and "
                                    + "non-deterministic ordering make fairness impossible to prove"),
                            new Rejected("Optimistic concurrency on the book", "retry storms exactly when the market is busiest"),
                            new Rejected("Distributed matching across nodes", "consensus per order adds milliseconds to the "
                                    + "one path where microseconds matter")),
                    List.of("Deterministic, replayable, trivially testable",
                            "Scale-out is by symbol (shard key), never by threads within a symbol"),
                    List.of("A single very hot symbol is capped by one core",
                            "The engine is a single point of failure per symbol until a warm standby replays the log"),
                    "ch15-classic-designs",
                    "one symbol's queue depth stays above 50% of capacity at peak, or failover RTO is not met"),

            new Adr(4, "HS256 now, RS256/ES256 when a second verifier exists",
                    "Access tokens are issued and verified by services in the same trust boundary today; a leaked "
                            + "signing key can mint any identity.",
                    "Sign JWTs with HS256 using a key ring with kid rotation and short (15 min) lifetimes; reject any "
                            + "other algorithm, including 'none'.",
                    List.of(new Rejected("RS256 from day one", "asymmetric keys let verifiers hold no secret, but add key "
                                    + "management and JWKS endpoints before there is a second verifier"),
                            new Rejected("Opaque tokens + introspection", "revocation is easy but every request pays a "
                                    + "network hop to the auth service, which then becomes a hard dependency"),
                            new Rejected("Server-side sessions", "needs sticky sessions or a shared store; poor fit for "
                                    + "mobile and third-party API clients")),
                    List.of("Verification is a local HMAC: microseconds, no network",
                            "Algorithm pinning removes the alg=none and algorithm-confusion attack classes"),
                    List.of("Every verifier holds the signing secret, so one compromised service can forge any token",
                            "Tokens cannot be revoked before expiry without an extra deny-list"),
                    "ch14-security",
                    "a service outside the platform team's trust boundary must verify tokens, or an external partner is onboarded"),

            new Adr(5, "Cursor (keyset) pagination for list endpoints",
                    "Order and trade history grows without bound and is written while clients page through it.",
                    "List endpoints return an opaque cursor encoding the last (created_at, id); the query is a seek, "
                            + "never an OFFSET.",
                    List.of(new Rejected("OFFSET/LIMIT", "cost grows with the page number and rows shift under the client, "
                                    + "producing duplicates and gaps"),
                            new Rejected("Page numbers with total count", "COUNT(*) on a large table is a slow query on "
                                    + "every request"),
                            new Rejected("GraphQL connections only", "same cursor idea but forces a GraphQL stack we do not have")),
                    List.of("Constant-time pages and stable results under concurrent inserts",
                            "Cursor is opaque so the sort key can change without breaking clients"),
                    List.of("No random access to 'page 37' and no cheap total count",
                            "Every sortable column needs a matching composite index"),
                    "ch04-api-design",
                    "a product requirement for jump-to-page or exact totals appears"),

            new Adr(6, "Idempotency keys on every mutating endpoint",
                    "Mobile clients on poor networks time out and retry; a retry of 'buy 1 BTC' must not buy twice.",
                    "Clients send an Idempotency-Key; the server stores (user, key) -> result with a TTL and replays "
                            + "the first result, rejecting a reused key with a different payload.",
                    List.of(new Rejected("Natural uniqueness only", "two identical legitimate orders are indistinguishable "
                                    + "from a retry"),
                            new Rejected("Exactly-once messaging", "not achievable end to end over an unreliable network; "
                                    + "at-least-once plus dedupe is the real thing"),
                            new Rejected("Tell clients not to retry", "pushes the failure to the user, who will retry anyway")),
                    List.of("Retries are always safe, so clients and gateways can retry aggressively",
                            "Keys are scoped per user, so one tenant cannot replay another's"),
                    List.of("The store is on the hot path and must be durable and shared in production, not in memory",
                            "TTL choice is a trade-off: too short breaks retries, too long grows storage"),
                    "ch02-distributed-systems",
                    "the key store becomes a latency or availability bottleneck"),

            new Adr(7, "Consistent hashing to shard by account",
                    "One Postgres primary will eventually be too small; resharding must not move most of the data.",
                    "When sharding is needed, route by account id on a consistent-hash ring with virtual nodes so adding "
                            + "a shard moves only ~1/N of the keys.",
                    List.of(new Rejected("hash(key) mod N", "changing N remaps almost every key: a full data migration"),
                            new Rejected("Range sharding by id", "monotonic ids put all new writes on the last shard (hot spot)"),
                            new Rejected("Directory/lookup service", "flexible but the directory becomes a new critical, "
                                    + "cached dependency to keep consistent")),
                    List.of("Incremental scale-out with bounded data movement",
                            "Accounts are the natural transaction boundary, so most transfers stay on one shard"),
                    List.of("Cross-account transfers across shards need a saga, not a local transaction",
                            "Range scans and global reports become scatter-gather queries"),
                    "ch09-partitioning-sharding",
                    "Ledger primary write utilisation stays above 60% after vertical scaling and read replicas"),

            new Adr(8, "Alert on SLO burn rate, not on raw symptoms",
                    "CPU and error-count alerts page people for non-events and miss slow degradations; users care "
                            + "about successful, fast orders.",
                    "Define SLOs (99.9% of order submissions succeed within 500 ms) and page on multi-window "
                            + "error-budget burn rate.",
                    List.of(new Rejected("Static thresholds on CPU/latency", "noisy, unrelated to user pain, and silent on "
                                    + "slow budget burn"),
                            new Rejected("Alert on every error", "one failing request is normal; paging on it trains people to ignore pages"),
                            new Rejected("No SLOs, dashboards only", "nobody is paged and nobody is accountable for reliability")),
                    List.of("Pages correlate with user-visible harm; the budget guides release speed",
                            "Fast burn pages immediately, slow burn opens a ticket"),
                    List.of("Needs agreed SLIs, good request-level metrics and discipline to maintain",
                            "Low-traffic endpoints give statistically noisy burn rates"),
                    "ch12-observability",
                    "traffic or product scope changes so the SLO no longer reflects what users value"));

    private AdrCatalog() { }

    public static List<Adr> all() {
        return ALL;
    }

    public static String renderMarkdown() {
        StringBuilder sb = new StringBuilder("# Tradewind Architecture Decision Records\n");
        for (Adr a : ALL) {
            sb.append("\n## ADR-").append(String.format("%03d", a.number())).append(": ").append(a.title()).append("\n\n");
            sb.append("**Context.** ").append(a.context()).append("\n\n");
            sb.append("**Decision.** ").append(a.decision()).append("\n\n");
            sb.append("**Rejected alternatives**\n\n");
            a.rejected().forEach(r -> sb.append("- ").append(r.option()).append(": ").append(r.reason()).append("\n"));
            sb.append("\n**Consequences**\n\n");
            a.consequences().forEach(c -> sb.append("- ").append(c).append("\n"));
            sb.append("\n**Downsides**\n\n");
            a.downsides().forEach(d -> sb.append("- ").append(d).append("\n"));
            sb.append("\n**Implemented in:** `").append(a.module()).append("`\n\n");
            sb.append("**Revisit when:** ").append(a.revisitWhen()).append("\n");
        }
        return sb.toString();
    }
}
