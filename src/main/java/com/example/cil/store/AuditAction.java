package com.example.cil.store;

/**
 * Every kind of decision the PBC records. The operator dashboard groups by these. Each declares which
 * way the data moved, so the dashboard can show for example {@code SALES → PBC} or {@code PBC → MARKETING}.
 */
public enum AuditAction {
    CHANGE_RECEIVED(Flow.INBOUND),
    DUPLICATE_IGNORED(Flow.INBOUND),
    STALE_DROPPED(Flow.INBOUND),
    ECHO_IGNORED(Flow.INBOUND),
    UNKNOWN_RECORD_IGNORED(Flow.INBOUND),
    ORGANIZATION_CREATED(Flow.INBOUND),
    IDENTITY_LINKED(Flow.MATCHING),
    AMBIGUOUS_MATCH(Flow.MATCHING),
    NO_COUNTERPART(Flow.MATCHING),
    MAPPING_GAP(Flow.INBOUND),
    DEAL_UPDATED(Flow.INBOUND),
    LIFECYCLE_CHANGED(Flow.INTERNAL),
    LIFECYCLE_UNCHANGED(Flow.INTERNAL),
    LIFECYCLE_CONFLICT(Flow.INBOUND),
    FIELD_CHANGE_REJECTED(Flow.INBOUND),
    FIELD_CHANGE_APPLIED(Flow.INBOUND),
    WRITE_APPLIED(Flow.OUTBOUND),
    WRITE_SKIPPED_UNCHANGED(Flow.OUTBOUND),
    WRITE_RETRY_SCHEDULED(Flow.OUTBOUND),
    DEAD_LETTERED(Flow.OUTBOUND),
    REPLAY_REQUESTED(Flow.OPERATOR),
    EVENT_PUBLISHED(Flow.PUBLISHED);

    /** Which way the data moved for a decision of this kind. */
    public enum Flow {
        /** A vendor's change coming into the PBC, and what the PBC did with it. */
        INBOUND,
        /** The PBC matching a record with its counterpart in a vendor system. */
        MATCHING,
        /** The PBC's own derivation. Shown as inbound when it was triggered by a vendor's edit. */
        INTERNAL,
        /** The PBC writing to a vendor system. */
        OUTBOUND,
        /** A person acting on the PBC through the ops API. */
        OPERATOR,
        /** The PBC publishing a business event to its consumers. */
        PUBLISHED
    }

    private final Flow flow;

    AuditAction(Flow flow) {
        this.flow = flow;
    }

    public Flow flow() {
        return flow;
    }
}
