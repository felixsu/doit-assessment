package com.example.cil.ops.web;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Formatting helpers for the dashboard templates ({@code ${@fmt...}}). */
@Component("fmt")
public class OpsFormat {
    private static final DateTimeFormatter TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC);

    private final JsonMapper json;

    public OpsFormat(JsonMapper json) {
        this.json = json;
    }

    public String json(Object value) {
        return value == null ? "" : json.writeValueAsString(value);
    }

    public String time(Instant instant) {
        return instant == null ? "" : TIME.format(instant) + "Z";
    }

    /** CSS class for an audit action, so problems stand out. */
    public String tone(Object action) {
        String a = String.valueOf(action);
        if (a.equals("DEAD_LETTERED") || a.equals("AMBIGUOUS_MATCH")) {
            return "bad";
        }
        if (a.equals("WRITE_RETRY_SCHEDULED") || a.equals("FIELD_CHANGE_REJECTED") || a.equals("LIFECYCLE_CONFLICT")
                || a.equals("MAPPING_GAP") || a.equals("STALE_DROPPED") || a.equals("NO_COUNTERPART")) {
            return "warn";
        }
        if (a.equals("DUPLICATE_IGNORED") || a.equals("ECHO_IGNORED") || a.equals("WRITE_SKIPPED_UNCHANGED")
                || a.equals("LIFECYCLE_UNCHANGED") || a.equals("UNKNOWN_RECORD_IGNORED")) {
            return "muted";
        }
        return "ok";
    }
}
