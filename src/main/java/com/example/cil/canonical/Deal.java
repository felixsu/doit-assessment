package com.example.cil.canonical;

import java.util.Map;

/**
 * A specific sales attempt with an Organization. Read-only projection, owned by the sales
 * system. Extensions hold the raw value of an {@link DealStage#Unmapped} stage.
 */
public record Deal(
        DealId id,
        OrganizationId organizationId,
        DealStage stage,
        DealOutcome outcome,
        Map<String, Map<String, Object>> extensions) {

    public Deal {
        extensions = extensions == null ? Map.of() : Map.copyOf(extensions);
    }
}
