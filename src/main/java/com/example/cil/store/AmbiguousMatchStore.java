package com.example.cil.store;

import com.example.cil.port.SystemRole;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Review queue of matches the PBC refused to make automatically. */
@Repository
public class AmbiguousMatchStore {
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Clock clock;

    public AmbiguousMatchStore(JdbcClient jdbc, JsonMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    /** Parks a match once; an identical open entry is not duplicated. */
    public void park(String subjectId, SystemRole source, String sourceId, SystemRole target, String matchKey,
                     List<String> candidateIds) {
        jdbc.sql("""
                insert into ambiguous_match (subject_id, source_role, source_id, target_role, match_key,
                                             candidate_ids, status, created_at)
                select :subject, :source, :sourceId, :target, :key, cast(:candidates as jsonb), 'OPEN', :at
                where not exists (select 1 from ambiguous_match where source_role = :source and source_id = :sourceId
                                  and target_role = :target and status = 'OPEN')
                """)
                .param("subject", subjectId).param("source", source.name()).param("sourceId", sourceId)
                .param("target", target.name()).param("key", matchKey)
                .param("candidates", json.writeValueAsString(candidateIds))
                .param("at", JsonColumns.ts(clock.instant()))
                .update();
    }

    public List<AmbiguousMatch> open() {
        return jdbc.sql("select * from ambiguous_match where status = 'OPEN' order by id").query(this::map).list();
    }

    private AmbiguousMatch map(ResultSet rs, int row) throws SQLException {
        return new AmbiguousMatch(rs.getLong("id"), rs.getString("subject_id"), rs.getString("source_role"),
                rs.getString("source_id"), rs.getString("target_role"), rs.getString("match_key"),
                json.readValue(rs.getString("candidate_ids"), new TypeReference<List<String>>() {
                }), rs.getString("status"), JsonColumns.instant(rs.getTimestamp("created_at")));
    }
}
