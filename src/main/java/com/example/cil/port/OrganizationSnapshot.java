package com.example.cil.port;

import com.example.cil.canonical.Industry;
import com.example.cil.canonical.LifecycleStage;
import java.util.Map;

/**
 * What a vendor holds for an organization, already translated to canonical terms. It has no
 * canonical id because the core issues ids. {@code lifecycleStage} is null when the vendor
 * value has no canonical meaning.
 */
public record OrganizationSnapshot(
        String displayName,
        String primaryDomain,
        Industry industry,
        LifecycleStage lifecycleStage,
        Map<String, Map<String, Object>> extensions) {

    public OrganizationSnapshot {
        extensions = extensions == null ? Map.of() : Map.copyOf(extensions);
    }
}
