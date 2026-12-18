package com.tradewind.ch01;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * An Architecture Decision Record (Day 3). The value of an ADR is the recorded alternatives and
 * consequences, so an ADR without them is rejected, and a decision's lifecycle is enforced:
 * PROPOSED -> ACCEPTED -> (DEPRECATED | SUPERSEDED). History is never edited, only superseded.
 */
public final class Adr {

    public enum Status { PROPOSED, ACCEPTED, DEPRECATED, SUPERSEDED }

    private static final Map<Status, List<Status>> ALLOWED = Map.of(
            Status.PROPOSED, List.of(Status.ACCEPTED),
            Status.ACCEPTED, List.of(Status.DEPRECATED, Status.SUPERSEDED),
            Status.DEPRECATED, List.of(),
            Status.SUPERSEDED, List.of());

    private final int number;
    private final String title;
    private final String context;
    private final String decision;
    private final List<String> alternativesConsidered;
    private final List<String> consequences;
    private Status status = Status.PROPOSED;
    private Integer supersededBy;

    public Adr(int number, String title, String context, String decision,
               List<String> alternativesConsidered, List<String> consequences) {
        if (number <= 0) throw new IllegalArgumentException("number must be positive");
        this.number = number;
        this.title = requireText(title, "title");
        this.context = requireText(context, "context");
        this.decision = requireText(decision, "decision");
        if (alternativesConsidered == null || alternativesConsidered.isEmpty()) {
            throw new IllegalArgumentException("an ADR must list at least one rejected alternative");
        }
        if (consequences == null || consequences.isEmpty()) {
            throw new IllegalArgumentException("an ADR must list consequences (including the downsides)");
        }
        this.alternativesConsidered = List.copyOf(alternativesConsidered);
        this.consequences = List.copyOf(consequences);
    }

    public void accept() {
        transitionTo(Status.ACCEPTED);
    }

    public void deprecate() {
        transitionTo(Status.DEPRECATED);
    }

    public void supersedeWith(Adr newer) {
        Objects.requireNonNull(newer, "newer");
        if (newer.number <= number) {
            throw new IllegalArgumentException("the superseding ADR must be newer");
        }
        transitionTo(Status.SUPERSEDED);
        this.supersededBy = newer.number;
    }

    private void transitionTo(Status next) {
        if (!ALLOWED.get(status).contains(next)) {
            throw new IllegalStateException("cannot move ADR-" + number + " from " + status + " to " + next);
        }
        status = next;
    }

    public String toMarkdown() {
        var sb = new StringBuilder();
        sb.append("# ADR-").append(number).append(": ").append(title).append("\n\n");
        sb.append("**Status:** ").append(status);
        if (supersededBy != null) sb.append(" by ADR-").append(supersededBy);
        sb.append("\n\n## Context\n").append(context).append("\n\n## Decision\n").append(decision);
        sb.append("\n\n## Alternatives considered\n");
        alternativesConsidered.forEach(a -> sb.append("- ").append(a).append('\n'));
        sb.append("\n## Consequences\n");
        consequences.forEach(c -> sb.append("- ").append(c).append('\n'));
        return sb.toString();
    }

    public int number() { return number; }
    public Status status() { return status; }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(field + " is required");
        return value;
    }
}
