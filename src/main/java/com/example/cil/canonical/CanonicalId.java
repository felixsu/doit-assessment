package com.example.cil.canonical;

import java.util.UUID;
import java.util.regex.Pattern;

/** Helpers for PBC-issued identifiers of the form {@code urn:cil:<kind>:<uuid>}. */
final class CanonicalId {
    private static final Pattern UUID_PATTERN =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    private CanonicalId() {
    }

    static String newValue(String kind) {
        return "urn:cil:" + kind + ":" + UUID.randomUUID();
    }

    static String requireValid(String kind, String value) {
        String prefix = "urn:cil:" + kind + ":";
        if (value == null || !value.startsWith(prefix)
                || !UUID_PATTERN.matcher(value.substring(prefix.length())).matches()) {
            throw new IllegalArgumentException("Not a canonical " + kind + " id: " + value);
        }
        return value;
    }
}
