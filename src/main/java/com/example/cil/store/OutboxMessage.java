package com.example.cil.store;

import com.example.cil.port.SystemRole;
import java.time.Instant;
import java.util.Map;

public record OutboxMessage(
        long id,
        Kind kind,
        String subjectId,
        SystemRole targetRole,
        Map<String, Object> payload,
        String causationId,
        Status status,
        int attempts,
        Instant nextAttemptAt,
        String lastError,
        Instant createdAt) {

    public enum Kind { VENDOR_WRITE, EVENT }

    public enum Status { PENDING, DONE, DEAD }
}
