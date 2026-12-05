package com.example.cil.canonical;

/**
 * Where an Organization or Person is in its relationship with us. Derived by the PBC, never
 * copied from a vendor, so it has no {@code Unmapped} value.
 *
 * <p>Constant names are the canonical wire values.
 */
public enum LifecycleStage {
    Prospect(1),
    MarketingQualified(2),
    SalesQualified(3),
    Opportunity(4),
    Customer(5),
    /** Outside the forward-only order: only set by an explicit fact (contract ended). */
    FormerCustomer(0),
    /** Outside the forward-only order. */
    Disqualified(0);

    private final int rank;

    LifecycleStage(int rank) {
        this.rank = rank;
    }

    /** Position in the forward-only order. Stages outside the order rank 0. */
    public int rank() {
        return rank;
    }
}
