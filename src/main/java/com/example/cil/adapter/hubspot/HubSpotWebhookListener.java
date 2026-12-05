package com.example.cil.adapter.hubspot;

import com.example.cil.adapter.Translation;
import com.example.cil.core.LifecycleSyncService;
import com.example.cil.port.VendorChange;
import com.example.cil.port.VendorRef;
import com.example.cil.store.AuditAction;
import com.example.cil.store.AuditLog;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Receives HubSpot webhooks. Returns 2xx only after the changes are committed, so a failure
 * makes HubSpot retry the delivery. Signature validation is cut from the slice.
 */
@RestController
public class HubSpotWebhookListener {
    private final HubSpotAdapter adapter;
    private final LifecycleSyncService sync;
    private final AuditLog audit;

    public HubSpotWebhookListener(HubSpotAdapter adapter, LifecycleSyncService sync, AuditLog audit) {
        this.adapter = adapter;
        this.sync = sync;
        this.audit = audit;
    }

    @PostMapping("/adapters/hubspot/webhook")
    public ResponseEntity<Map<String, Object>> receive(@RequestBody String body) {
        return ResponseEntity.ok(Map.of("processed", onWebhook(body)));
    }

    public int onWebhook(String webhookJson) {
        Translation t = adapter.translate(webhookJson);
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
