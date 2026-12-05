package com.example.cil.store;

import com.example.cil.port.SystemRole;
import java.time.Clock;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Processed-message ledger: the idempotency key of every handled inbound change. */
@Repository
public class LedgerStore {
    private final JdbcClient jdbc;
    private final Clock clock;

    public LedgerStore(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * Records the key in the current transaction. Returns false if it was already recorded,
     * meaning this delivery is a duplicate. Rolled back with the transaction if processing fails.
     */
    public boolean tryRecord(SystemRole role, String nativeId, String sourceVersion) {
        return jdbc.sql("""
                insert into processed_message (system_role, native_id, source_version, processed_at)
                values (:role, :id, :version, :at) on conflict do nothing
                """)
                .param("role", role.name()).param("id", nativeId).param("version", sourceVersion)
                .param("at", JsonColumns.ts(clock.instant()))
                .update() == 1;
    }
}
