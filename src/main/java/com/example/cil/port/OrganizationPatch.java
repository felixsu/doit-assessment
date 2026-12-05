package com.example.cil.port;

import java.util.Map;

/**
 * A partial update in canonical terms: only the fields present are written, fields left out
 * are never touched (assumption A2). Values are canonical (enum constants or strings).
 */
public record OrganizationPatch(Map<OrganizationField, Object> fields) {

    public OrganizationPatch {
        fields = Map.copyOf(fields);
    }

    public static OrganizationPatch of(OrganizationField field, Object value) {
        return new OrganizationPatch(Map.of(field, value));
    }
}
