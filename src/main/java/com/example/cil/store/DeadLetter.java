package com.example.cil.store;

import java.time.Instant;
import java.util.Map;

public record DeadLetter(long id, long outboxId, String subjectId, String targetRole, Map<String, Object> payload,
                         String error, int attempts, Instant createdAt, Instant replayedAt) {
}
