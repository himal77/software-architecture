package com.tradewind.ch16;

import com.tradewind.ch16.governance.AdrCatalog;
import com.tradewind.ch16.governance.AdrCatalog.Adr;
import com.tradewind.ch16.governance.FailureModeReview;
import com.tradewind.ch16.governance.FailureModeReview.Row;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class GovernanceTest {

    @Test
    void catalogHasEightNumberedAdrs() {
        List<Adr> all = AdrCatalog.all();
        assertThat(all).hasSize(8);
        assertThat(all.stream().map(Adr::number).toList()).containsExactly(1, 2, 3, 4, 5, 6, 7, 8);
        assertThat(all.stream().map(Adr::title).collect(Collectors.toSet())).hasSize(8);
    }

    @Test
    void everyAdrIsDefensible() {
        for (Adr a : AdrCatalog.all()) {
            String who = "ADR-" + a.number();
            assertThat(a.rejected()).as(who + " rejected alternatives").hasSizeGreaterThanOrEqualTo(2);
            a.rejected().forEach(r -> assertThat(r.reason()).as(who + " reason for " + r.option()).hasSizeGreaterThan(20));
            assertThat(a.downsides()).as(who + " downsides").isNotEmpty();
            a.downsides().forEach(d -> assertThat(d).as(who + " downside is substantive").hasSizeGreaterThan(20));
            assertThat(a.consequences()).as(who + " consequences").isNotEmpty();
            assertThat(a.revisitWhen()).as(who + " revisit trigger").hasSizeGreaterThan(15);
            assertThat(a.context()).as(who + " context").isNotBlank();
            assertThat(a.decision()).as(who + " decision").isNotBlank();
        }
    }

    @Test
    void everyAdrPointsAtAChapterModuleThatReallyExists() {
        for (Adr a : AdrCatalog.all()) {
            assertThat(TradewindDirs.tradewind().resolve(a.module()).resolve("pom.xml"))
                    .as("module of ADR-%d", a.number()).exists();
            assertThat(TradewindDirs.chapters().resolve(a.module())).as("chapter folder of ADR-%d", a.number()).isDirectory();
        }
    }

    @Test
    void markdownRenderingContainsEveryAdrAndItsKeySections() {
        String md = AdrCatalog.renderMarkdown();
        assertThat(md).startsWith("# Tradewind Architecture Decision Records");
        for (Adr a : AdrCatalog.all()) {
            assertThat(md).contains("## ADR-" + String.format("%03d", a.number()) + ": " + a.title());
            assertThat(md).contains(a.revisitWhen()).contains("`" + a.module() + "`");
            a.rejected().forEach(r -> assertThat(md).contains("- " + r.option() + ": " + r.reason()));
        }
        assertThat(md.split("\\*\\*Revisit when:\\*\\*", -1)).hasSize(9);
        assertThat(md.split("\\*\\*Downsides\\*\\*", -1)).hasSize(9);
    }

    @Test
    void failureReviewCoversAtLeastTenModesAcrossDistinctComponents() {
        List<Row> rows = FailureModeReview.rows();
        assertThat(rows.size()).isGreaterThanOrEqualTo(10);
        assertThat(rows.stream().map(Row::component).collect(Collectors.toSet())).hasSizeGreaterThanOrEqualTo(10);
        for (Row r : rows) {
            assertThat(List.of(r.component(), r.failure(), r.blastRadius(), r.detection(), r.mitigation()))
                    .as("row %s is fully filled in", r.component()).allMatch(s -> s != null && s.length() > 10);
        }
    }

    @Test
    void everyMitigationChapterExistsAndTheSliceChaptersAreCovered() {
        Set<String> used = FailureModeReview.rows().stream().map(Row::mitigationModule).collect(Collectors.toSet());
        for (String module : used) {
            assertThat(TradewindDirs.tradewind().resolve(module).resolve("src/main")).as(module).isDirectory();
        }
        assertThat(used).contains("ch02-distributed-systems", "ch03-networking-resilience", "ch12-observability",
                "ch14-security", "ch15-classic-designs");
    }

    @Test
    void failureReviewRendersAsAMarkdownTable() throws Exception {
        String md = FailureModeReview.renderMarkdown();
        assertThat(md.lines().count()).isEqualTo(FailureModeReview.rows().size() + 2L);
        assertThat(md).startsWith("| Component |");
        assertThat(Files.exists(TradewindDirs.tradewind())).isTrue();
    }
}
