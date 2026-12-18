package com.tradewind.ch14;

import com.tradewind.ch14.AuditLog.Entry;
import com.tradewind.ch14.TestSupport.MutableClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static com.tradewind.ch14.TestSupport.T0;
import static org.assertj.core.api.Assertions.assertThat;

class AuditLogTest {
    AuditLog log;

    @BeforeEach
    void setUp() {
        var clock = new MutableClock(T0);
        log = new AuditLog(clock);
        for (int i = 0; i < 5; i++) {
            log.append("user" + i, "ORDER_PLACED", "order " + i);
            clock.advance(Duration.ofSeconds(1));
        }
    }

    @Test
    void untouchedChainVerifies() {
        assertThat(log.verify()).isTrue();
        assertThat(log.size()).isEqualTo(5);
    }

    @Test
    void firstEntryLinksToGenesis() {
        assertThat(log.rawStorage().get(0).prevHash()).isEqualTo(AuditLog.GENESIS);
    }

    @Test
    void editingAnEntryIsDetected() {
        Entry e = log.rawStorage().get(2);
        log.rawStorage().set(2, new Entry(e.seq(), e.at(), "mallory", e.action(), e.detail(), e.prevHash(), e.hash()));
        assertThat(log.verify()).isFalse();
        assertThat(log.firstCorruptIndex()).hasValue(2);
    }

    @Test
    void attackerRecomputingOneHashStillBreaksTheNextLink() {
        // A smarter attacker rewrites entry 1 AND its hash; entry 2's prevHash no longer matches, so the lie propagates.
        var forged = new AuditLog(new MutableClock(T0));
        Entry fake = forged.append("mallory", "ORDER_PLACED", "order 1");
        Entry orig = log.rawStorage().get(1);
        log.rawStorage().set(1, new Entry(1, orig.at(), fake.actor(), fake.action(), fake.detail(), AuditLog.GENESIS, fake.hash()));
        assertThat(log.verify()).isFalse();
    }

    @Test
    void deletingAnEntryIsDetected() {
        log.rawStorage().remove(2);
        assertThat(log.verify()).isFalse();
        assertThat(log.firstCorruptIndex()).hasValue(2);
    }

    @Test
    void truncatingTheTailNeedsTheAnchoredHeadToBeSeen() {
        String anchored = log.headHash();
        log.rawStorage().remove(4);
        assertThat(log.verify()).isTrue();            // the chain alone cannot see it...
        assertThat(log.verify(anchored)).isFalse();   // ...an externally stored head hash can.
    }

    @Test
    void fieldBoundariesAreNotAmbiguous() {
        var a = new AuditLog(new MutableClock(T0));
        var b = new AuditLog(new MutableClock(T0));
        assertThat(a.append("ab", "c", "d").hash()).isNotEqualTo(b.append("a", "bc", "d").hash());
    }
}
