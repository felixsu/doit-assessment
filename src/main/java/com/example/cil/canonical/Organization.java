package com.example.cil.canonical;

import java.util.Map;

/**
 * A company or institution that people belong to and that we might sell to.
 *
 * @param id             PBC-issued identifier
 * @param displayName    name people use for the organization
 * @param primaryDomain  main web domain, normalised (matching key), may be null
 * @param industry       industry, may be null
 * @param lifecycleStage derived by the PBC
 * @param hasPurchased   Marketing's broader "customer"; v1: true when a Won Deal exists
 * @param extensions     vendor-specific data with no canonical meaning, by source namespace
 * @param version        PBC-assigned, increases on every change
 */
public record Organization(
        OrganizationId id,
        String displayName,
        String primaryDomain,
        Industry industry,
        LifecycleStage lifecycleStage,
        boolean hasPurchased,
        Map<String, Map<String, Object>> extensions,
        long version) {

    public Organization {
        extensions = extensions == null ? Map.of() : Map.copyOf(extensions);
    }
}
