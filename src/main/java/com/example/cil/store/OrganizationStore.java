package com.example.cil.store;

import com.example.cil.canonical.Industry;
import com.example.cil.canonical.LifecycleStage;
import com.example.cil.canonical.Organization;
import com.example.cil.canonical.OrganizationId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Read projection of canonical Organizations. */
@Repository
public class OrganizationStore {
    private final JdbcClient jdbc;
    private final JsonColumns json;
    private final Clock clock;

    public OrganizationStore(JdbcClient jdbc, JsonColumns json, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    public Optional<Organization> find(OrganizationId id) {
        return jdbc.sql("select * from organization where id = :id")
                .param("id", id.value()).query(this::map).optional();
    }

    /** Locks the row for the rest of the transaction: one writer per subject at a time. */
    public Optional<Organization> lock(OrganizationId id) {
        return jdbc.sql("select * from organization where id = :id for update")
                .param("id", id.value()).query(this::map).optional();
    }

    public Optional<Organization> findByDomain(String domain) {
        return jdbc.sql("select * from organization where primary_domain = :d")
                .param("d", domain).query(this::map).optional();
    }

    public List<Organization> all(int limit) {
        return jdbc.sql("select * from organization order by display_name limit :limit")
                .param("limit", limit).query(this::map).list();
    }

    public void insert(Organization o) {
        jdbc.sql("""
                insert into organization (id, display_name, primary_domain, industry, lifecycle_stage,
                                          has_purchased, extensions, version, updated_at)
                values (:id, :name, :domain, :industry, :stage, :purchased, cast(:ext as jsonb), :version, :at)
                """)
                .param("id", o.id().value())
                .param("name", o.displayName())
                .param("domain", o.primaryDomain())
                .param("industry", o.industry() == null ? null : o.industry().name())
                .param("stage", o.lifecycleStage().name())
                .param("purchased", o.hasPurchased())
                .param("ext", json.write(o.extensions()))
                .param("version", o.version())
                .param("at", JsonColumns.ts(clock.instant()))
                .update();
    }

    /** Writes the new state; the caller passes the already-incremented version. */
    public void update(Organization o) {
        jdbc.sql("""
                update organization set display_name = :name, primary_domain = :domain, industry = :industry,
                       lifecycle_stage = :stage, has_purchased = :purchased, extensions = cast(:ext as jsonb),
                       version = :version, updated_at = :at
                where id = :id
                """)
                .param("id", o.id().value())
                .param("name", o.displayName())
                .param("domain", o.primaryDomain())
                .param("industry", o.industry() == null ? null : o.industry().name())
                .param("stage", o.lifecycleStage().name())
                .param("purchased", o.hasPurchased())
                .param("ext", json.write(o.extensions()))
                .param("version", o.version())
                .param("at", JsonColumns.ts(clock.instant()))
                .update();
    }

    private Organization map(ResultSet rs, int row) throws SQLException {
        String industry = rs.getString("industry");
        return new Organization(
                new OrganizationId(rs.getString("id")),
                rs.getString("display_name"),
                rs.getString("primary_domain"),
                industry == null ? null : Industry.valueOf(industry),
                LifecycleStage.valueOf(rs.getString("lifecycle_stage")),
                rs.getBoolean("has_purchased"),
                json.readExtensions(rs.getString("extensions")),
                rs.getLong("version"));
    }
}
