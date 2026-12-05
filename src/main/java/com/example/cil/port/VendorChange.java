package com.example.cil.port;

/**
 * An inbound change from a connected system, translated by its adapter into canonical terms.
 * {@code sourceVersion} is the vendor's version or modification time for the change, and
 * together with the record ref forms the idempotency key.
 */
public sealed interface VendorChange permits VendorChange.DealChanged, VendorChange.OrganizationFieldEdited {

    VendorRef subject();

    String sourceVersion();

    /** Who made the change, as the vendor reports it (for the audit trail). */
    String changedBy();

    /**
     * A deal changed in the sales system. Carries the deal and its organization as they are now.
     */
    record DealChanged(
            VendorRef subject,
            String sourceVersion,
            long sourceOrder,
            String changedBy,
            DealSnapshot deal,
            VendorRef organizationRef,
            OrganizationSnapshot organization) implements VendorChange {
    }

    /**
     * A single organization field was edited by a person in a connected system.
     *
     * @param value    the canonical value, or null when the vendor value has no canonical meaning
     * @param rawValue the vendor's own value, kept for the audit trail
     */
    record OrganizationFieldEdited(
            VendorRef subject,
            String sourceVersion,
            String changedBy,
            OrganizationField field,
            Object value,
            String rawValue) implements VendorChange {
    }
}
