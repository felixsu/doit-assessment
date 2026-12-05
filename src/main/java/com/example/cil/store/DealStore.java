package com.example.cil.store;

import com.example.cil.canonical.Deal;
import com.example.cil.canonical.DealId;
import com.example.cil.canonical.DealOutcome;
import com.example.cil.canonical.DealStage;
import com.example.cil.canonical.OrganizationId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Read-only projection of Deals, owned by the sales system. */
@Repository
public class DealStore {
    private final JdbcClient jdbc;
    private final JsonColumns json;
    private final Clock clock;

    public DealStore(JdbcClient jdbc, JsonColumns json, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    public Optional<Deal> find(DealId id) {
        return jdbc.sql("select * from deal where id = :id").param("id", id.value()).query(this::map).optional();
    }

    public List<Deal> ofOrganization(OrganizationId id) {
        return jdbc.sql("select * from deal where organization_id = :id order by id")
                .param("id", id.value()).query(this::map).list();
    }

    public void upsert(Deal d) {
        jdbc.sql("""
                insert into deal (id, organization_id, stage, outcome, extensions, updated_at)
                values (:id, :org, :stage, :outcome, cast(:ext as jsonb), :at)
                on conflict (id) do update set organization_id = excluded.organization_id, stage = excluded.stage,
                    outcome = excluded.outcome, extensions = excluded.extensions, updated_at = excluded.updated_at
                """)
                .param("id", d.id().value())
                .param("org", d.organizationId().value())
                .param("stage", d.stage().name())
                .param("outcome", d.outcome().name())
                .param("ext", json.write(d.extensions()))
                .param("at", JsonColumns.ts(clock.instant()))
                .update();
    }

    private Deal map(ResultSet rs, int row) throws SQLException {
        return new Deal(
                new DealId(rs.getString("id")),
                new OrganizationId(rs.getString("organization_id")),
                DealStage.valueOf(rs.getString("stage")),
                DealOutcome.valueOf(rs.getString("outcome")),
                json.readExtensions(rs.getString("extensions")));
    }
}
