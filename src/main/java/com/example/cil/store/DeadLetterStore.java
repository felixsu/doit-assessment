package com.example.cil.store;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Messages that failed for good, with the error and payload, replayable. */
@Repository
public class DeadLetterStore {
    private final JdbcClient jdbc;
    private final JsonColumns json;
    private final Clock clock;

    public DeadLetterStore(JdbcClient jdbc, JsonColumns json, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    public long insert(OutboxMessage m, int attempts, String error) {
        return jdbc.sql("""
                insert into dead_letter (outbox_id, subject_id, target_role, payload, error, attempts, created_at)
                values (:outbox, :subject, :target, cast(:payload as jsonb), :error, :attempts, :at) returning id
                """)
                .param("outbox", m.id()).param("subject", m.subjectId())
                .param("target", m.targetRole() == null ? null : m.targetRole().name())
                .param("payload", json.write(m.payload())).param("error", error).param("attempts", attempts)
                .param("at", JsonColumns.ts(clock.instant()))
                .query(Long.class).single();
    }

    public List<DeadLetter> all(int limit) {
        return jdbc.sql("select * from dead_letter order by id desc limit :limit")
                .param("limit", limit).query(this::map).list();
    }

    public long openCount() {
        return jdbc.sql("select count(*) from dead_letter where replayed_at is null").query(Long.class).single();
    }

    public Optional<DeadLetter> find(long id) {
        return jdbc.sql("select * from dead_letter where id = :id").param("id", id).query(this::map).optional();
    }

    public void markReplayed(long id) {
        jdbc.sql("update dead_letter set replayed_at = :at where id = :id")
                .param("id", id).param("at", JsonColumns.ts(clock.instant())).update();
    }

    private DeadLetter map(ResultSet rs, int row) throws SQLException {
        return new DeadLetter(rs.getLong("id"), rs.getLong("outbox_id"), rs.getString("subject_id"),
                rs.getString("target_role"), json.readMap(rs.getString("payload")), rs.getString("error"),
                rs.getInt("attempts"), JsonColumns.instant(rs.getTimestamp("created_at")),
                JsonColumns.instant(rs.getTimestamp("replayed_at")));
    }
}
