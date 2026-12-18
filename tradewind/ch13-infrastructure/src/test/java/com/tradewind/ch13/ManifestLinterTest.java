package com.tradewind.ch13;

import static org.assertj.core.api.Assertions.assertThat;

import com.tradewind.ch13.ManifestLinter.Rule;
import com.tradewind.ch13.ManifestLinter.Violation;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ManifestLinterTest {
    private static final Path K8S = Path.of("src/main/k8s"); // surefire runs with the module directory as cwd

    private static String bad(String name) throws IOException {
        try (var in = ManifestLinterTest.class.getResourceAsStream("/bad/" + name + ".yaml")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** A bad Deployment plus the good PDB/HPA/NetworkPolicy, so ONLY the defect under test can fire. */
    private static Set<Rule> rulesFiredBy(String badName) throws IOException {
        String support = Files.readString(K8S.resolve("pdb.yaml")) + "\n---\n" + Files.readString(K8S.resolve("hpa.yaml"))
                + "\n---\n" + Files.readString(K8S.resolve("networkpolicy.yaml"));
        return ManifestLinter.lint(bad(badName) + "\n---\n" + support).stream()
                .map(Violation::rule).collect(Collectors.toSet());
    }

    @Test
    void shippedManifestsHaveZeroViolations() throws IOException {
        assertThat(ManifestLinter.lintDirectory(K8S)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
            "no-probes,PROBES_MISSING",
            "latest-tag,IMAGE_TAG_NOT_PINNED",
            "untagged-image,IMAGE_TAG_NOT_PINNED",
            "no-limits,RESOURCES_MISSING",
            "runs-as-root,RUNS_AS_ROOT",
            "writable-fs,WRITABLE_ROOT_FS",
            "privilege-escalation,PRIVILEGE_ESCALATION",
            "single-replica,SINGLE_REPLICA",
            "no-topology-spread,NO_TOPOLOGY_SPREAD"})
    void eachBadManifestTripsExactlyItsRule(String file, Rule expected) throws IOException {
        assertThat(rulesFiredBy(file)).containsExactly(expected);
    }

    @Test
    void deploymentAloneMissesPdbHpaAndNetworkPolicy() throws IOException {
        String deploymentOnly = Files.readString(K8S.resolve("deployment.yaml"));
        assertThat(ManifestLinter.lint(deploymentOnly)).extracting(Violation::rule)
                .containsExactlyInAnyOrder(Rule.NO_PDB, Rule.NO_HPA, Rule.NO_NETWORK_POLICY);
    }

    @Test
    void violationsNameTheOffendingResource() throws IOException {
        List<Violation> v = ManifestLinter.lint(bad("latest-tag"));
        assertThat(v).anySatisfy(x -> assertThat(x.toString()).contains("Deployment/orders-service/orders").contains("latest"));
    }

    @Test
    void imagePinningDetectionHandlesRegistryPortsAndDigests() {
        assertThat(ManifestLinter.isPinned("registry:5000/app")).isFalse();      // port, not a tag
        assertThat(ManifestLinter.isPinned("registry:5000/app:1.2.3")).isTrue();
        assertThat(ManifestLinter.isPinned("app@sha256:abc")).isTrue();
        assertThat(ManifestLinter.isPinned("app:latest")).isFalse();
        assertThat(ManifestLinter.isPinned("app")).isFalse();
    }

    @Test
    void nonDeploymentDocumentsAreIgnored() {
        assertThat(ManifestLinter.lint("apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: x\n")).isEmpty();
    }

    @Test
    void dockerfileFollowsTheSameDiscipline() throws IOException {
        String d = Files.readString(Path.of("Dockerfile"));
        assertThat(d).doesNotContain(":latest").contains("USER 10001").contains("AS build");
        assertThat(d.lines().filter(l -> l.startsWith("FROM"))).hasSize(2).allMatch(l -> l.contains(":"));
    }
}
