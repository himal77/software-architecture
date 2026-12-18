package com.tradewind.ch13;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Twelve-factor "III. Config": everything that varies between deploys comes from environment variables, so the
 * same image runs unchanged in test and production. Misconfiguration must stop the process at boot (fail fast)
 * and report ALL problems at once; discovering a missing variable at 3am on the first request is the alternative.
 * Secrets are wrapped so that logging the config object cannot leak them.
 */
public record TwelveFactorConfig(String dbUrl, Secret dbPassword, int port, String logLevel, Duration shutdownDrain) {

    /** Masks itself in toString; the raw value needs an explicit reveal() call that is easy to grep for in review. */
    public record Secret(String value) {
        public String reveal() { return value; }
        @Override public String toString() { return "Secret[****]"; }
    }

    public static class ConfigException extends RuntimeException {
        private final List<String> problems;
        public ConfigException(List<String> problems) {
            super("Invalid configuration: " + String.join("; ", problems));
            this.problems = List.copyOf(problems);
        }
        public List<String> problems() { return problems; }
    }

    public static TwelveFactorConfig from(Map<String, String> env) {
        List<String> problems = new ArrayList<>();
        String dbUrl = required(env, "DB_URL", problems);
        String password = required(env, "DB_PASSWORD", problems);
        int port = integer(env, "PORT", 8080, problems);
        String level = env.getOrDefault("LOG_LEVEL", "INFO");
        int drainSeconds = integer(env, "SHUTDOWN_DRAIN_SECONDS", 10, problems);
        if (port < 1 || port > 65535) problems.add("PORT out of range: " + port);
        if (!problems.isEmpty()) throw new ConfigException(problems);
        return new TwelveFactorConfig(dbUrl, new Secret(password), port, level, Duration.ofSeconds(drainSeconds));
    }

    // Problem messages name the variable but never echo its value, because the value may be a secret.
    private static String required(Map<String, String> env, String key, List<String> problems) {
        String v = env.get(key);
        if (v == null || v.isBlank()) { problems.add(key + " is required"); return null; }
        return v;
    }

    private static int integer(Map<String, String> env, String key, int def, List<String> problems) {
        String v = env.get(key);
        if (v == null || v.isBlank()) return def;
        try { return Integer.parseInt(v.trim()); }
        catch (NumberFormatException e) { problems.add(key + " must be an integer"); return def; }
    }
}
