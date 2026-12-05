package com.example.cil.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** The dashboard shows which way data moved for every audited decision. */
class AuditEntryDirectionTest {

    private static AuditEntry entry(AuditAction action, String role) {
        return new AuditEntry(1, "urn:cil:org:x", role, null, action, Map.of(), null, Instant.EPOCH);
    }

    @Test
    void showsTheDirectionByRole() {
        assertThat(entry(AuditAction.CHANGE_RECEIVED, "SALES").direction()).isEqualTo("SALES → PBC");
        assertThat(entry(AuditAction.LIFECYCLE_CONFLICT, "MARKETING").direction()).isEqualTo("MARKETING → PBC");
        assertThat(entry(AuditAction.WRITE_APPLIED, "MARKETING").direction()).isEqualTo("PBC → MARKETING");
        assertThat(entry(AuditAction.DEAD_LETTERED, "SALES").direction()).isEqualTo("PBC → SALES");
        assertThat(entry(AuditAction.IDENTITY_LINKED, "MARKETING").direction()).isEqualTo("PBC ↔ MARKETING");
        assertThat(entry(AuditAction.LIFECYCLE_CHANGED, null).direction()).isEqualTo("PBC");
        assertThat(entry(AuditAction.LIFECYCLE_UNCHANGED, "MARKETING").direction()).isEqualTo("MARKETING → PBC");
        assertThat(entry(AuditAction.EVENT_PUBLISHED, null).direction()).isEqualTo("PBC → CONSUMERS");
        assertThat(entry(AuditAction.REPLAY_REQUESTED, null).direction()).isEqualTo("OPERATOR → PBC");
    }

    @ParameterizedTest
    @EnumSource(AuditAction.class)
    void everyDecisionHasADirection(AuditAction action) {
        assertThat(entry(action, "SALES").direction()).contains("PBC");
        assertThat(entry(action, "SALES").flowKind()).isNotBlank();
    }
}
