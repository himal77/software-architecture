package com.tradewind.ch16;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Fitness functions over the repository layout itself: the rules the book states, enforced by the build. */
class RepositoryFitnessTest {

    private static final String CAPSTONE = "ch16-architecture-defense";
    private static final Set<String> SCANNED_EXTENSIONS =
            Set.of("java", "md", "xml", "json", "properties", "yml", "yaml", "txt", "sql", "html", "py", "js");
    private static final Set<String> SKIPPED_DIRS = Set.of("target", ".git", ".idea", "node_modules");

    private static List<Path> chapterPoms() throws IOException {
        try (Stream<Path> dirs = Files.list(TradewindDirs.tradewind())) {
            return dirs.filter(d -> d.getFileName().toString().matches("ch\\d\\d-.+"))
                    .map(d -> d.resolve("pom.xml")).filter(Files::exists).sorted().toList();
        }
    }

    private static List<String> tradewindDependencies(Path pom) throws Exception {
        var factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        Document doc = factory.newDocumentBuilder().parse(pom.toFile());
        NodeList deps = doc.getElementsByTagName("dependency");
        List<String> found = new ArrayList<>();
        for (int i = 0; i < deps.getLength(); i++) {
            Element dep = (Element) deps.item(i);
            String group = text(dep, "groupId");
            if ("com.tradewind".equals(group)) found.add(text(dep, "artifactId"));
        }
        return found;
    }

    private static String text(Element parent, String tag) {
        NodeList n = parent.getElementsByTagName(tag);
        return n.getLength() == 0 ? "" : n.item(0).getTextContent().trim();
    }

    @Test
    void allSixteenChapterModulesAreFoundAndListedInTheParent() throws Exception {
        List<Path> poms = chapterPoms();
        assertThat(poms).hasSize(16);
        String parent = Files.readString(TradewindDirs.tradewind().resolve("pom.xml"));
        for (Path pom : poms) {
            String module = pom.getParent().getFileName().toString();
            assertThat(parent).contains("<module>" + module + "</module>");
        }
    }

    @Test
    void noChapterModuleOtherThanTheCapstoneDependsOnAnotherChapterModule() throws Exception {
        for (Path pom : chapterPoms()) {
            String module = pom.getParent().getFileName().toString();
            if (module.equals(CAPSTONE)) continue;
            assertThat(tradewindDependencies(pom))
                    .as("%s must stay independently buildable (independence rule)", module)
                    .isEmpty();
        }
    }

    @Test
    void theCapstoneIsTheOnlyModuleWithChapterDependenciesAndTheRuleIsNotVacuous() throws Exception {
        Path capstone = TradewindDirs.tradewind().resolve(CAPSTONE).resolve("pom.xml");
        assertThat(tradewindDependencies(capstone)).contains(
                "ch02-distributed-systems", "ch03-networking-resilience", "ch12-observability",
                "ch14-security", "ch15-classic-designs");
    }

    @Test
    void noSourceFileMentionsTheForbiddenBrandName() throws IOException {
        String forbidden = ("bit" + "panda").toLowerCase(Locale.ROOT);       // built from parts so this file is clean too
        List<Path> offenders = new ArrayList<>();
        int scanned = 0;
        for (Path root : List.of(TradewindDirs.tradewind(), TradewindDirs.chapters())) {
            try (Stream<Path> files = Files.walk(root)) {
                List<Path> candidates = files.filter(Files::isRegularFile)
                        .filter(p -> !insideSkippedDir(root, p))
                        .filter(p -> SCANNED_EXTENSIONS.contains(extension(p))).collect(Collectors.toList());
                scanned += candidates.size();
                for (Path p : candidates) {
                    if (Files.readString(p).toLowerCase(Locale.ROOT).contains(forbidden)) offenders.add(p);
                }
            }
        }
        assertThat(scanned).as("the scan must actually see files").isGreaterThan(100);
        assertThat(offenders).isEmpty();
    }

    private static boolean insideSkippedDir(Path root, Path file) {
        for (Path part : root.relativize(file)) {
            if (SKIPPED_DIRS.contains(part.toString())) return true;
        }
        return false;
    }

    private static String extension(Path p) {
        String n = p.getFileName().toString();
        int dot = n.lastIndexOf('.');
        return dot < 0 ? "" : n.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
