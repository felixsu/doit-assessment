package com.example.cil.store;

import com.example.cil.port.SystemRole;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Identity cross-reference: the only place vendor ids are tied to canonical ids. */
@Repository
public class XrefStore {
    private final JdbcClient jdbc;
    private final Clock clock;

    public XrefStore(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public record Link(SystemRole role, String nativeId, String canonicalId, String systemName,
                       String matchRule, Instant createdAt) {
    }

    public Optional<String> canonicalId(SystemRole role, String nativeId) {
        return jdbc.sql("select canonical_id from xref where system_role = :role and native_id = :id")
                .param("role", role.name()).param("id", nativeId)
                .query(String.class).optional();
    }

    public Optional<String> nativeId(String canonicalId, SystemRole role) {
        return jdbc.sql("select native_id from xref where canonical_id = :cid and system_role = :role")
                .param("cid", canonicalId).param("role", role.name())
                .query(String.class).optional();
    }

    public void link(SystemRole role, String nativeId, String canonicalId, String systemName, String matchRule) {
        jdbc.sql("""
                insert into xref (system_role, native_id, canonical_id, system_name, match_rule, created_at)
                values (:role, :id, :cid, :name, :rule, :at)
                """)
                .param("role", role.name()).param("id", nativeId).param("cid", canonicalId)
                .param("name", systemName).param("rule", matchRule)
                .param("at", JsonColumns.ts(clock.instant()))
                .update();
    }

    public List<Link> linksOf(String canonicalId) {
        return jdbc.sql("select * from xref where canonical_id = :cid order by system_role")
                .param("cid", canonicalId)
                .query((rs, i) -> new Link(SystemRole.valueOf(rs.getString("system_role")),
                        rs.getString("native_id"), rs.getString("canonical_id"), rs.getString("system_name"),
                        rs.getString("match_rule"), JsonColumns.instant(rs.getTimestamp("created_at"))))
                .list();
    }
}
