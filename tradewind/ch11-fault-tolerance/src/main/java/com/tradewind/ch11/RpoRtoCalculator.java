package com.tradewind.ch11;

import java.time.Duration;

/**
 * Disaster recovery in two numbers. RPO (recovery point objective) = how much DATA you can lose, measured
 * in time. RTO (recovery time objective) = how long you may be DOWN. They are driven by different design
 * choices: RPO by how often data is copied, RTO by how long detection plus restore takes.
 */
public final class RpoRtoCalculator {
    private final Duration rpo;
    private final Duration rto;

    private RpoRtoCalculator(Duration rpo, Duration rto) {
        this.rpo = rpo;
        this.rto = rto;
    }

    /**
     * Periodic backups: the worst case is the disaster striking just BEFORE the next backup, so the whole
     * interval is lost. RTO = notice the failure + restore + verify.
     */
    public static RpoRtoCalculator fromBackups(Duration backupInterval, Duration detection, Duration restore, Duration verify) {
        return new RpoRtoCalculator(backupInterval, detection.plus(restore).plus(verify));
    }

    /** Asynchronous replication: the worst case loss is the replication lag. A hot standby also fails over fast. */
    public static RpoRtoCalculator fromReplication(Duration replicationLag, Duration detection, Duration failover) {
        return new RpoRtoCalculator(replicationLag, detection.plus(failover));
    }

    public Duration rpo() { return rpo; }

    public Duration rto() { return rto; }

    public boolean meets(Duration targetRpo, Duration targetRto) {
        return rpo.compareTo(targetRpo) <= 0 && rto.compareTo(targetRto) <= 0;
    }
}
