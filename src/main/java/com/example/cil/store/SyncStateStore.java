package com.example.cil.store;

import com.example.cil.port.SystemRole;
import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Per vendor record: the last processed source order (to drop stale changes) and the values the
 * PBC last wrote there (to recognise its own echoes and skip unchanged writes).
 */
@Repository
public class SyncStateStore {
    private final JdbcClient jdbc;
    private final JsonColumns json;
    private final Clock clock;

    public SyncStateStore(JdbcClient jdbc, JsonColumns json, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    public Optional<Long> lastSourceOrder(SystemRole role, String nativeId) {
        return jdbc.sql("select last_source_order from sync_state where system_role = :role and native_id = :id")
                .param("role", role.name()).param("id", nativeId)
                .query((rs, i) -> (Long) rs.getObject("last_source_order", Long.class))
                .optional()
                .filter(v -> v != null);
    }

    public void recordSourceOrder(SystemRole role, String nativeId, long order) {
        jdbc.sql("""
                insert into sync_state (system_role, native_id, last_source_order, updated_at)
                values (:role, :id, :order, :at)
                on conflict (system_role, native_id) do update
                    set last_source_order = excluded.last_source_order, updated_at = excluded.updated_at
                """)
                .param("role", role.name()).param("id", nativeId).param("order", order)
                .param("at", JsonColumns.ts(clock.instant()))
                .update();
    }

    public Map<String, Object> lastWritten(SystemRole role, String nativeId) {
        return jdbc.sql("select last_written from sync_state where system_role = :role and native_id = :id")
                .param("role", role.name()).param("id", nativeId)
                .query(String.class).optional()
                .map(json::readMap)
                .orElse(Map.of());
    }

    public void recordWritten(SystemRole role, String nativeId, Map<String, Object> values) {
        Map<String, Object> merged = new HashMap<>(lastWritten(role, nativeId));
        merged.putAll(values);
        jdbc.sql("""
                insert into sync_state (system_role, native_id, last_written, updated_at)
                values (:role, :id, cast(:written as jsonb), :at)
                on conflict (system_role, native_id) do update
                    set last_written = excluded.last_written, updated_at = excluded.updated_at
                """)
                .param("role", role.name()).param("id", nativeId).param("written", json.write(merged))
                .param("at", JsonColumns.ts(clock.instant()))
                .update();
    }
}
