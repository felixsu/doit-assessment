package com.example.cil.store;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Stand-in for the event broker: a topic table keyed by eventId. Publishing the same envelope
 * twice is a no-op, mirroring consumer-side dedup on eventId.
 */
@Repository
public class EventStore {
    private final JdbcClient jdbc;
    private final JsonColumns json;
    private final Clock clock;

    public EventStore(JdbcClient jdbc, JsonColumns json, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    /** Returns true if the event was newly published. */
    public boolean publish(Map<String, Object> envelope) {
        return jdbc.sql("""
                insert into published_event (event_id, type, subject_id, subject_version, envelope, published_at)
                values (:id, :type, :subject, :version, cast(:env as jsonb), :at) on conflict do nothing
                """)
                .param("id", UUID.fromString((String) envelope.get("eventId")))
                .param("type", envelope.get("type"))
                .param("subject", envelope.get("subjectId"))
                .param("version", ((Number) envelope.get("subjectVersion")).longValue())
                .param("env", json.write(envelope))
                .param("at", JsonColumns.ts(clock.instant()))
                .update() == 1;
    }

    public List<PublishedEvent> recent(int limit) {
        return jdbc.sql("select * from published_event order by published_at desc, subject_version desc limit :limit")
                .param("limit", limit).query(this::map).list();
    }

    public List<PublishedEvent> ofSubject(String subjectId) {
        return jdbc.sql("select * from published_event where subject_id = :s order by subject_version, published_at")
                .param("s", subjectId).query(this::map).list();
    }

    public List<PublishedEvent> ofType(String type) {
        return jdbc.sql("select * from published_event where type = :t order by published_at")
                .param("t", type).query(this::map).list();
    }

    private PublishedEvent map(ResultSet rs, int row) throws SQLException {
        return new PublishedEvent(rs.getString("event_id"), rs.getString("type"), rs.getString("subject_id"),
                rs.getLong("subject_version"), json.readMap(rs.getString("envelope")),
                JsonColumns.instant(rs.getTimestamp("published_at")));
    }
}
