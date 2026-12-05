package com.example.cil.canonical;

import java.util.Map;

/**
 * A human we can identify, by at least an email address. Part of the schema and the mappers;
 * not used by the closed-won slice.
 */
public record Person(
        PersonId id,
        String email,
        String givenName,
        String familyName,
        OrganizationId organizationId,
        LifecycleStage lifecycleStage,
        Consent consent,
        Map<String, Map<String, Object>> extensions,
        long version) {

    public Person {
        extensions = extensions == null ? Map.of() : Map.copyOf(extensions);
    }
}
