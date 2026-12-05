package com.example.cil.store;

import java.time.Instant;
import java.util.List;

public record AmbiguousMatch(long id, String subjectId, String sourceRole, String sourceId, String targetRole,
                             String matchKey, List<String> candidateIds, String status, Instant createdAt) {
}
