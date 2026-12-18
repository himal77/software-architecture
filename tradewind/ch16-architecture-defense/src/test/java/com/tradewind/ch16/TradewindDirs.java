package com.tradewind.ch16;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/** Robustly finds the tradewind directory (the one whose pom.xml is the parent) whatever the working directory. */
final class TradewindDirs {
    private TradewindDirs() { }

    static Path tradewind() {
        try {
            Path start = Paths.get(TradewindDirs.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            for (Path p = start; p != null; p = p.getParent()) {
                if (isParent(p)) return p;
            }
        } catch (URISyntaxException | RuntimeException ignored) {
            // fall through to the working directory
        }
        for (Path p = Paths.get("").toAbsolutePath(); p != null; p = p.getParent()) {
            if (isParent(p)) return p;
            if (isParent(p.resolve("tradewind"))) return p.resolve("tradewind");
        }
        throw new IllegalStateException("cannot locate the tradewind parent directory");
    }

    static Path chapters() {
        return tradewind().resolveSibling("chapters");
    }

    private static boolean isParent(Path dir) {
        Path pom = dir.resolve("pom.xml");
        try {
            return Files.isRegularFile(pom) && Files.readString(pom).contains("<artifactId>tradewind-parent</artifactId>");
        } catch (IOException e) {
            return false;
        }
    }
}
