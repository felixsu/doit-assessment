package com.example.cil.store;

import java.time.Instant;
import java.util.Map;

public record PublishedEvent(String eventId, String type, String subjectId, long subjectVersion,
                             Map<String, Object> envelope, Instant publishedAt) {
}
