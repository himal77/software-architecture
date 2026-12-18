package com.tradewind.ch01;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class AdrTest {

    private Adr adr(int n) {
        return new Adr(n, "Use Postgres for the ledger", "We need ACID transfers between wallets.",
                "Use PostgreSQL.", List.of("MongoDB: weaker multi-document transactions"),
                List.of("Vertical scaling limits; we will shard by account later"));
    }

    @Test
    void walksThroughTheLifecycle() {
        Adr a = adr(1);
        assertThat(a.status()).isEqualTo(Adr.Status.PROPOSED);
        a.accept();
        assertThat(a.status()).isEqualTo(Adr.Status.ACCEPTED);
    }

    @Test
    void cannotSkipAcceptance() {
        assertThatThrownBy(() -> adr(1).deprecate()).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void supersedingRecordsTheReplacementAndFreezesTheOldDecision() {
        Adr old = adr(1);
        old.accept();
        Adr newer = adr(2);
        old.supersedeWith(newer);

        assertThat(old.status()).isEqualTo(Adr.Status.SUPERSEDED);
        assertThat(old.toMarkdown()).contains("SUPERSEDED by ADR-2");
        assertThatThrownBy(old::accept).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void anAdrWithoutAlternativesOrConsequencesIsRejected() {
        assertThatThrownBy(() -> new Adr(1, "t", "c", "d", List.of(), List.of("x")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("alternative");
        assertThatThrownBy(() -> new Adr(1, "t", "c", "d", List.of("x"), List.of()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("consequences");
    }
}
