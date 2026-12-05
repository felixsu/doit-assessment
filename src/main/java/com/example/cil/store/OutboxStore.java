package com.example.cil.store;

import com.example.cil.port.SystemRole;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Transactional outbox. Rows are inserted in the same transaction as the state change. */
@Repository
public class OutboxStore {
    private final JdbcClient jdbc;
    private final JsonColumns json;
    private final Clock clock;

    public OutboxStore(JdbcClient jdbc, JsonColumns json, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    public long enqueueVendorWrite(String subjectId, SystemRole target, Map<String, Object> payload, String causationId) {
        return insert(OutboxMessage.Kind.VENDOR_WRITE, subjectId, target, payload, causationId);
    }

    public long enqueueEvent(String subjectId, Map<String, Object> envelope, String causationId) {
        return insert(OutboxMessage.Kind.EVENT, subjectId, null, envelope, causationId);
    }

    private long insert(OutboxMessage.Kind kind, String subjectId, SystemRole target, Map<String, Object> payload,
                        String causationId) {
        Instant now = clock.instant();
        return jdbc.sql("""
                insert into outbox (kind, subject_id, target_role, payload, causation_id, status, attempts,
                                    next_attempt_at, created_at, updated_at)
                values (:kind, :subject, :target, cast(:payload as jsonb), :causation, 'PENDING', 0, :now, :now, :now)
                returning id
                """)
                .param("kind", kind.name()).param("subject", subjectId)
                .param("target", target == null ? null : target.name())
                .param("payload", json.write(payload)).param("causation", causationId)
                .param("now", JsonColumns.ts(now))
                .query(Long.class).single();
    }

    /**
     * Due messages, at most one per (subject, target) and always the oldest pending one, so a
     * message waiting on a retry holds back later messages for the same record (per-subject order).
     */
    public List<OutboxMessage> due(int limit) {
        return jdbc.sql("""
                select * from (
                    select distinct on (subject_id, coalesce(target_role, kind)) *
                    from outbox where status = 'PENDING'
                    order by subject_id, coalesce(target_role, kind), id
                ) oldest
                where next_attempt_at <= :now
                order by id limit :limit
                """)
                .param("now", JsonColumns.ts(clock.instant())).param("limit", limit)
                .query(this::map).list();
    }

    /** Locks one pending message for processing; empty if another worker has it or it is done. */
    public Optional<OutboxMessage> lockPending(long id) {
        return jdbc.sql("select * from outbox where id = :id and status = 'PENDING' for update skip locked")
                .param("id", id).query(this::map).optional();
    }

    public Optional<OutboxMessage> find(long id) {
        return jdbc.sql("select * from outbox where id = :id").param("id", id).query(this::map).optional();
    }

    public void markDone(long id, int attempts) {
        jdbc.sql("update outbox set status = 'DONE', attempts = :a, last_error = null, updated_at = :now where id = :id")
                .param("id", id).param("a", attempts).param("now", JsonColumns.ts(clock.instant())).update();
    }

    public void scheduleRetry(long id, int attempts, Instant next, String error) {
        jdbc.sql("""
                update outbox set attempts = :a, next_attempt_at = :next, last_error = :err, updated_at = :now
                where id = :id
                """)
                .param("id", id).param("a", attempts).param("next", JsonColumns.ts(next)).param("err", error)
                .param("now", JsonColumns.ts(clock.instant())).update();
    }

    public void markDead(long id, int attempts, String error) {
        jdbc.sql("update outbox set status = 'DEAD', attempts = :a, last_error = :err, updated_at = :now where id = :id")
                .param("id", id).param("a", attempts).param("err", error)
                .param("now", JsonColumns.ts(clock.instant())).update();
    }

    public void resetForReplay(long id) {
        Instant now = clock.instant();
        jdbc.sql("""
                update outbox set status = 'PENDING', attempts = 0, next_attempt_at = :now, updated_at = :now
                where id = :id and status = 'DEAD'
                """)
                .param("id", id).param("now", JsonColumns.ts(now)).update();
    }

    public Map<OutboxMessage.Status, Long> countByStatus() {
        Map<OutboxMessage.Status, Long> counts = new java.util.EnumMap<>(OutboxMessage.Status.class);
        jdbc.sql("select status, count(*) as n from outbox group by status")
                .query((rs, i) -> counts.put(OutboxMessage.Status.valueOf(rs.getString("status")), rs.getLong("n")))
                .list();
        return counts;
    }

    public long pendingWithRetries() {
        return jdbc.sql("select count(*) from outbox where status = 'PENDING' and attempts > 0")
                .query(Long.class).single();
    }

    public List<OutboxMessage> pending(int limit) {
        return jdbc.sql("select * from outbox where status = 'PENDING' order by id limit :limit")
                .param("limit", limit).query(this::map).list();
    }

    private OutboxMessage map(ResultSet rs, int row) throws SQLException {
        String target = rs.getString("target_role");
        return new OutboxMessage(
                rs.getLong("id"),
                OutboxMessage.Kind.valueOf(rs.getString("kind")),
                rs.getString("subject_id"),
                target == null ? null : SystemRole.valueOf(target),
                json.readMap(rs.getString("payload")),
                rs.getString("causation_id"),
                OutboxMessage.Status.valueOf(rs.getString("status")),
                rs.getInt("attempts"),
                JsonColumns.instant(rs.getTimestamp("next_attempt_at")),
                rs.getString("last_error"),
                JsonColumns.instant(rs.getTimestamp("created_at")));
    }
}
