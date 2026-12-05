package com.example.cil.core;

import java.util.List;

/**
 * Deterministic matching (DESIGN.md section 6): zero candidates means no match, exactly one
 * links, more than one never auto-merges and is parked for review.
 */
public final class IdentityMatcher {

    public sealed interface Result permits None, One, Ambiguous {
    }

    public record None() implements Result {
    }

    public record One(String id) implements Result {
    }

    public record Ambiguous(List<String> candidates) implements Result {
    }

    private IdentityMatcher() {
    }

    public static Result match(List<String> candidateIds) {
        List<String> distinct = candidateIds.stream().distinct().sorted().toList();
        return switch (distinct.size()) {
            case 0 -> new None();
            case 1 -> new One(distinct.getFirst());
            default -> new Ambiguous(distinct);
        };
    }
}
