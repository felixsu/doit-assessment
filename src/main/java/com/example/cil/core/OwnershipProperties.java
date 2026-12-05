package com.example.cil.core;

import com.example.cil.port.OrganizationField;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Field ownership, loaded from {@code ownership.yml} (DESIGN.md section 2, rule 5). */
@ConfigurationProperties(prefix = "cil.ownership")
public record OwnershipProperties(Map<OrganizationField, OwnerRule> organization) {

    public enum OwnerRule {
        /** Always the sales system. */
        SALES,
        /** Always the marketing system. */
        MARKETING,
        /** Marketing until the organization exists in the sales system, then sales for good. */
        SALES_AFTER_HANDOVER,
        /** Derived by the PBC; any vendor edit is a request. */
        PBC
    }

    public OwnershipProperties {
        organization = organization == null ? Map.of() : Map.copyOf(organization);
    }
}
