package com.example.cil.store;

import com.example.cil.port.SystemRole;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Append-only audit trail of every decision, queryable per record. */
@Repository
public class AuditLog {
    private final JdbcClient jdbc;
    private final JsonColumns json;
    private final Clock clock;

    public AuditLog(JdbcClient jdbc, JsonColumns json, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    public void record(String subjectId, SystemRole role, String nativeId, AuditAction action,
                       Map<String, ?> detail, String causationId) {
        jdbc.sql("""
                insert into audit_log (subject_id, system_role, native_id, action, detail, causation_id, created_at)
                values (:subject, :role, :nativeId, :action, cast(:detail as jsonb), :causation, :at)
                """)
                .param("subject", subjectId)
                .param("role", role == null ? null : role.name())
                .param("nativeId", nativeId)
                .param("action", action.name())
                .param("detail", json.write(detail))
                .param("causation", causationId)
                .param("at", JsonColumns.ts(clock.instant()))
                .update();
    }

    /**
     * Everything recorded for an Organization: entries about it, about its deals, entries logged
     * against any of their vendor ids, and entries sharing a causation id with any of those (so the
     * CHANGE_RECEIVED that started a flow appears even if it predates the record).
     */
    public List<AuditEntry> history(String subjectId) {
        return jdbc.sql("""
                with subjects as (
                    select :subject as id
                    union select d.id from deal d where d.organization_id = :subject
                ), direct as (
                    select a.* from audit_log a
                    where a.subject_id in (select id from subjects)
                       or exists (select 1 from xref x
                                  where x.canonical_id in (select id from subjects)
                                    and x.system_role = a.system_role and x.native_id = a.native_id)
                )
                select * from audit_log a
                where a.id in (select id from direct)
                   or a.causation_id in (select causation_id from direct where causation_id is not null)
                order by a.id
                """)
                .param("subject", subjectId)
                .query(this::map)
                .list();
    }

    public List<AuditEntry> recent(int limit) {
        return jdbc.sql("select * from audit_log order by id desc limit :limit")
                .param("limit", limit)
                .query(this::map)
                .list();
    }

    public List<AuditEntry> byAction(AuditAction action, int limit) {
        return jdbc.sql("select * from audit_log where action = :action order by id desc limit :limit")
                .param("action", action.name())
                .param("limit", limit)
                .query(this::map)
                .list();
    }

    public Map<AuditAction, Long> countsSince(Duration window) {
        Map<AuditAction, Long> counts = new EnumMap<>(AuditAction.class);
        jdbc.sql("select action, count(*) as n from audit_log where created_at >= :since group by action")
                .param("since", JsonColumns.ts(clock.instant().minus(window)))
                .query((rs, i) -> counts.put(AuditAction.valueOf(rs.getString("action")), rs.getLong("n")))
                .list();
        return counts;
    }

    private AuditEntry map(ResultSet rs, int row) throws SQLException {
        return new AuditEntry(
                rs.getLong("id"),
                rs.getString("subject_id"),
                rs.getString("system_role"),
                rs.getString("native_id"),
                AuditAction.valueOf(rs.getString("action")),
                json.readMap(rs.getString("detail")),
                rs.getString("causation_id"),
                JsonColumns.instant(rs.getTimestamp("created_at")));
    }
}
