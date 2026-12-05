package com.example.cil.store;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Reads and writes jsonb columns and timestamps. */
@Component
public class JsonColumns {
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, Map<String, Object>>> EXT = new TypeReference<>() {
    };

    private final JsonMapper json;

    public JsonColumns(JsonMapper json) {
        this.json = json;
    }

    public String write(Object value) {
        return json.writeValueAsString(value == null ? Map.of() : value);
    }

    public Map<String, Object> readMap(String value) {
        return value == null ? Map.of() : json.readValue(value, MAP);
    }

    public Map<String, Map<String, Object>> readExtensions(String value) {
        return value == null ? Map.of() : json.readValue(value, EXT);
    }

    public static Timestamp ts(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    public static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
