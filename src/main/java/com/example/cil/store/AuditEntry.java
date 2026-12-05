package com.example.cil.store;

import java.time.Instant;
import java.util.Map;

public record AuditEntry(
        long id,
        String subjectId,
        String systemRole,
        String nativeId,
        AuditAction action,
        Map<String, Object> detail,
        String causationId,
        Instant at) {
}
