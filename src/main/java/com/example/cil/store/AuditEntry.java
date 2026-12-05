package com.example.cil.store;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.Map;

public record AuditEntry(
        long id,
        String subjectId,
        String systemRole,
        String nativeId,
        AuditAction action,
        Map<String, Object> detail,
        String causationId,
        Instant at) {

    /**
     * Which way the data moved, by system role: {@code SALES → PBC} (a vendor's change coming in),
     * {@code PBC → MARKETING} (the PBC writing), {@code PBC ↔ MARKETING} (matching a counterpart),
     * {@code PBC} (its own derivation), {@code PBC → CONSUMERS} (an event published) or
     * {@code OPERATOR → PBC}.
     */
    @JsonProperty("direction")
    public String direction() {
        String system = systemRole == null ? "?" : systemRole;
        return switch (action.flow()) {
            case INBOUND -> system + " → PBC";
            case MATCHING -> "PBC ↔ " + system;
            case INTERNAL -> systemRole == null ? "PBC" : system + " → PBC";
            case OUTBOUND -> "PBC → " + system;
            case OPERATOR -> "OPERATOR → PBC";
            case PUBLISHED -> "PBC → CONSUMERS";
        };
    }

    /** {@code in}, {@code out}, {@code match}, {@code internal}, {@code operator} or {@code published}: for styling. */
    public String flowKind() {
        return switch (action.flow()) {
            case INBOUND -> "in";
            case MATCHING -> "match";
            case INTERNAL -> systemRole == null ? "internal" : "in";
            case OUTBOUND -> "out";
            case OPERATOR -> "operator";
            case PUBLISHED -> "published";
        };
    }
}
