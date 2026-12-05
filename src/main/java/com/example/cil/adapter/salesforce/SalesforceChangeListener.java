package com.example.cil.adapter.salesforce;

import com.example.cil.adapter.Translation;
import com.example.cil.core.LifecycleSyncService;
import com.example.cil.port.VendorChange;
import com.example.cil.port.VendorRef;
import com.example.cil.store.AuditAction;
import com.example.cil.store.AuditLog;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Receives Salesforce change events. In production this would be a Pub/Sub API subscriber
 * (replaying from the last stored replay id); in the slice the internal trigger calls it.
 * A failure propagates so the delivery is not acknowledged and will be redelivered.
 */
@Component
public class SalesforceChangeListener {
    private static final Logger log = LoggerFactory.getLogger(SalesforceChangeListener.class);

    private final SalesforceAdapter adapter;
    private final LifecycleSyncService sync;
    private final AuditLog audit;

    public SalesforceChangeListener(SalesforceAdapter adapter, LifecycleSyncService sync, AuditLog audit) {
        this.adapter = adapter;
        this.sync = sync;
        this.audit = audit;
    }

    public int onChangeEvent(String changeEventJson) {
        Translation t = adapter.translate(changeEventJson);
        if (t.ignoredReason() != null) {
            log.info("Salesforce change event ignored: {}", t.ignoredReason());
        }
        for (VendorRef echo : t.echoes()) {
            audit.record(null, echo.role(), echo.nativeId(), AuditAction.ECHO_IGNORED,
                    Map.of("reason", t.ignoredReason()), null);
        }
        for (VendorChange change : t.changes()) {
            sync.handle(change);
        }
        return t.changes().size();
    }
}
