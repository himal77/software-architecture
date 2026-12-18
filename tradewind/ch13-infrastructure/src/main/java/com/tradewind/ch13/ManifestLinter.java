package com.tradewind.ch13;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * Policy-as-code for Kubernetes manifests: the production rules a reviewer would otherwise have to remember are
 * executed in CI on every change. Real clusters enforce the same ideas with admission controllers (Kyverno, OPA
 * Gatekeeper, Pod Security Standards); a linter gives the author feedback before the pull request is even opened.
 */
public final class ManifestLinter {

    public enum Rule {
        PROBES_MISSING, IMAGE_TAG_NOT_PINNED, RESOURCES_MISSING, RUNS_AS_ROOT, WRITABLE_ROOT_FS,
        PRIVILEGE_ESCALATION, SINGLE_REPLICA, NO_TOPOLOGY_SPREAD, NO_PDB, NO_HPA, NO_NETWORK_POLICY
    }

    public record Violation(Rule rule, String resource, String message) {
        @Override public String toString() { return rule + " [" + resource + "] " + message; }
    }

    private ManifestLinter() {}

    public static List<Violation> lintDirectory(Path dir) throws IOException {
        StringBuilder all = new StringBuilder();
        try (Stream<Path> files = Files.list(dir)) {
            for (Path p : files.filter(f -> f.toString().endsWith(".yaml")).sorted().toList())
                all.append("---\n").append(Files.readString(p)).append('\n');
        }
        return lint(all.toString());
    }

    /** Lints a (possibly multi-document) YAML string. Set-level rules (PDB, HPA, NetworkPolicy) look at all documents together. */
    public static List<Violation> lint(String yamlText) {
        List<Map<String, Object>> docs = new ArrayList<>();
        // SafeConstructor: manifests are untrusted input; never let YAML instantiate arbitrary classes.
        for (Object o : new Yaml(new SafeConstructor(new LoaderOptions())).loadAll(yamlText))
            if (o instanceof Map<?, ?> m) docs.add(cast(m));

        List<Violation> out = new ArrayList<>();
        boolean hasPdb = docs.stream().anyMatch(d -> "PodDisruptionBudget".equals(d.get("kind")));
        boolean hasHpa = docs.stream().anyMatch(d -> "HorizontalPodAutoscaler".equals(d.get("kind")));
        boolean hasNetPol = docs.stream().anyMatch(d -> "NetworkPolicy".equals(d.get("kind")));

        for (Map<String, Object> doc : docs) {
            if (!"Deployment".equals(doc.get("kind"))) continue;
            String name = "Deployment/" + str(map(doc, "metadata").get("name"));
            Map<String, Object> spec = map(doc, "spec");
            Map<String, Object> podSpec = map(map(spec, "template"), "spec");

            Object replicas = spec.get("replicas");
            if (!(replicas instanceof Number n) || n.intValue() < 2)
                out.add(new Violation(Rule.SINGLE_REPLICA, name, "replicas must be >= 2 to survive a node drain"));
            if (list(podSpec, "topologySpreadConstraints").isEmpty())
                out.add(new Violation(Rule.NO_TOPOLOGY_SPREAD, name, "replicas may all land in one zone"));
            if (!hasPdb) out.add(new Violation(Rule.NO_PDB, name, "no PodDisruptionBudget: a node drain can evict every pod"));
            if (!hasHpa) out.add(new Violation(Rule.NO_HPA, name, "no HorizontalPodAutoscaler"));
            if (!hasNetPol) out.add(new Violation(Rule.NO_NETWORK_POLICY, name, "no NetworkPolicy: all pods can talk to all pods"));

            Map<String, Object> podSecurity = map(podSpec, "securityContext");
            for (Map<String, Object> c : list(podSpec, "containers")) lintContainer(name + "/" + str(c.get("name")), c, podSecurity, out);
        }
        return out;
    }

    private static void lintContainer(String where, Map<String, Object> c, Map<String, Object> podSecurity, List<Violation> out) {
        String image = str(c.get("image"));
        if (!isPinned(image))
            out.add(new Violation(Rule.IMAGE_TAG_NOT_PINNED, where, "image '" + image + "' has no tag, or uses :latest"));

        for (String probe : List.of("startupProbe", "livenessProbe", "readinessProbe"))
            if (map(c, probe).isEmpty()) out.add(new Violation(Rule.PROBES_MISSING, where, "missing " + probe));

        Map<String, Object> res = map(c, "resources");
        // CPU limits are deliberately NOT required: they cause throttling; memory limits ARE required: memory cannot be reclaimed.
        if (map(res, "requests").get("cpu") == null || map(res, "requests").get("memory") == null || map(res, "limits").get("memory") == null)
            out.add(new Violation(Rule.RESOURCES_MISSING, where, "need requests.cpu, requests.memory and limits.memory"));

        Map<String, Object> sec = map(c, "securityContext");
        boolean nonRoot = Boolean.TRUE.equals(sec.getOrDefault("runAsNonRoot", podSecurity.get("runAsNonRoot")));
        if (!nonRoot) out.add(new Violation(Rule.RUNS_AS_ROOT, where, "runAsNonRoot must be true"));
        if (!Boolean.TRUE.equals(sec.get("readOnlyRootFilesystem")))
            out.add(new Violation(Rule.WRITABLE_ROOT_FS, where, "readOnlyRootFilesystem must be true"));
        if (!Boolean.FALSE.equals(sec.get("allowPrivilegeEscalation")))
            out.add(new Violation(Rule.PRIVILEGE_ESCALATION, where, "allowPrivilegeEscalation must be false"));
    }

    /** A pinned image has an explicit tag other than 'latest', or a digest. Registry ports (host:5000/img) are not tags. */
    static boolean isPinned(String image) {
        if (image.contains("@sha256:")) return true;
        int slash = image.lastIndexOf('/');
        int colon = image.lastIndexOf(':');
        if (colon <= slash) return false;
        return !image.substring(colon + 1).equals("latest");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cast(Map<?, ?> m) { return (Map<String, Object>) m; }

    private static Map<String, Object> map(Map<String, Object> parent, String key) {
        return parent.get(key) instanceof Map<?, ?> m ? cast(m) : Map.of();
    }

    private static List<Map<String, Object>> list(Map<String, Object> parent, String key) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (parent.get(key) instanceof List<?> l) for (Object o : l) if (o instanceof Map<?, ?> m) out.add(cast(m));
        return out;
    }

    private static String str(Object o) { return o == null ? "" : o.toString(); }
}
