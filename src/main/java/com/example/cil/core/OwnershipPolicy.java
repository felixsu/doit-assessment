package com.example.cil.core;

import com.example.cil.port.OrganizationField;
import com.example.cil.port.SystemRole;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Answers "who owns this field of this record right now". */
@Component
public class OwnershipPolicy {
    private final OwnershipProperties properties;

    public OwnershipPolicy(OwnershipProperties properties) {
        this.properties = properties;
    }

    /**
     * The owning system for a field, or empty when the PBC itself owns it (derived fields).
     *
     * @param linkedToSales whether the organization exists in (is linked to) the sales system
     */
    public Optional<SystemRole> ownerOf(OrganizationField field, boolean linkedToSales) {
        OwnershipProperties.OwnerRule rule = properties.organization().get(field);
        if (rule == null) {
            throw new IllegalStateException("No ownership rule configured for Organization." + field);
        }
        return switch (rule) {
            case SALES -> Optional.of(SystemRole.SALES);
            case MARKETING -> Optional.of(SystemRole.MARKETING);
            case SALES_AFTER_HANDOVER -> Optional.of(linkedToSales ? SystemRole.SALES : SystemRole.MARKETING);
            case PBC -> Optional.empty();
        };
    }

    public OwnershipProperties.OwnerRule ruleOf(OrganizationField field) {
        return properties.organization().get(field);
    }
}
