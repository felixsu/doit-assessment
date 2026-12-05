package com.example.cil.core;

import com.example.cil.canonical.SchemaVersion;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Builds event envelopes (DESIGN.md section 4). The eventId is fixed when the event is put in
 * the outbox, so a retried dispatch republishes the same id and consumers can deduplicate.
 */
final class Events {
    static final String ORGANIZATION_LIFECYCLE_CHANGED = "OrganizationLifecycleChanged";
    static final String DEAL_WON = "DealWon";
    static final String DEAL_LOST = "DealLost";

    private Events() {
    }

    static Map<String, Object> envelope(String type, String subjectId, long subjectVersion, Instant occurredAt,
                                        String causationId, Map<String, Object> data) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("eventId", UUID.randomUUID().toString());
        e.put("type", type);
        e.put("schemaVersion", SchemaVersion.CURRENT);
        e.put("subjectId", subjectId);
        e.put("subjectVersion", subjectVersion);
        e.put("occurredAt", occurredAt.toString());
        e.put("causationId", causationId);
        e.put("data", data);
        return e;
    }
}
