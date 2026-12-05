package com.example.cil.dispatch;

import com.example.cil.core.AdapterRegistry;
import com.example.cil.port.OrganizationField;
import com.example.cil.port.OrganizationPatch;
import com.example.cil.port.VendorException;
import com.example.cil.store.AuditAction;
import com.example.cil.store.AuditLog;
import com.example.cil.store.DeadLetterStore;
import com.example.cil.store.EventStore;
import com.example.cil.store.OutboxMessage;
import com.example.cil.store.OutboxStore;
import com.example.cil.store.SyncStateStore;
import com.example.cil.store.XrefStore;
import com.example.cil.canonical.Industry;
import com.example.cil.canonical.LifecycleStage;
import java.time.Clock;
import java.time.Duration;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.random.RandomGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Delivers due outbox messages. Each message is handled in its own transaction, locked with
 * SKIP LOCKED so parallel workers never take the same one. A failure is classified: rate
 * limits and transient errors are retried with backoff, permanent errors and exhausted
 * retries are dead-lettered. Every outcome is audited.
 */
@Component
public class OutboxDispatcher {
    private static final Logger log = LoggerFactory.getLogger(OutboxDispatcher.class);

    private final OutboxStore outbox;
    private final EventStore events;
    private final DeadLetterStore deadLetters;
    private final XrefStore xref;
    private final SyncStateStore syncState;
    private final AuditLog audit;
    private final AdapterRegistry adapters;
    private final RetryPolicy retryPolicy;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final RandomGenerator random = RandomGenerator.getDefault();

    public OutboxDispatcher(OutboxStore outbox, EventStore events, DeadLetterStore deadLetters, XrefStore xref,
                            SyncStateStore syncState, AuditLog audit, AdapterRegistry adapters,
                            RetryPolicy retryPolicy, TransactionTemplate tx, Clock clock) {
        this.outbox = outbox;
        this.events = events;
        this.deadLetters = deadLetters;
        this.xref = xref;
        this.syncState = syncState;
        this.audit = audit;
        this.adapters = adapters;
        this.retryPolicy = retryPolicy;
        this.tx = tx;
        this.clock = clock;
    }

    /** Processes every message due now. Returns how many were attempted. */
    public int runOnce() {
        int attempted = 0;
        for (OutboxMessage due : outbox.due(100)) {
            Boolean processed = tx.execute(status -> outbox.lockPending(due.id()).map(this::process).orElse(false));
            if (Boolean.TRUE.equals(processed)) {
                attempted++;
            }
        }
        return attempted;
    }

    private boolean process(OutboxMessage m) {
        int attempt = m.attempts() + 1;
        try {
            switch (m.kind()) {
                case EVENT -> publish(m);
                case VENDOR_WRITE -> write(m, attempt);
            }
            outbox.markDone(m.id(), attempt);
        } catch (VendorException.RateLimited e) {
            retryOrDeadLetter(m, attempt, e.retryAfter(), "rate limited: " + e.getMessage());
        } catch (VendorException.Transient e) {
            retryOrDeadLetter(m, attempt, null, "transient: " + e.getMessage());
        } catch (VendorException.Permanent e) {
            deadLetter(m, attempt, "permanent: " + e.getMessage());
        } catch (RuntimeException e) {
            log.error("Unexpected failure dispatching outbox message {}", m.id(), e);
            deadLetter(m, attempt, "unexpected: " + e);
        }
        return true;
    }

    private void publish(OutboxMessage m) {
        if (events.publish(m.payload())) {
            audit.record(m.subjectId(), null, null, AuditAction.EVENT_PUBLISHED,
                    Map.of("type", m.payload().get("type"), "eventId", m.payload().get("eventId"),
                            "subjectVersion", m.payload().get("subjectVersion")), m.causationId());
        }
    }

    @SuppressWarnings("unchecked")
    private void write(OutboxMessage m, int attempt) {
        String nativeId = xref.nativeId(m.subjectId(), m.targetRole()).orElseThrow(() ->
                new VendorException.Permanent("no " + m.targetRole() + " record linked to " + m.subjectId(), null));
        Map<String, Object> fields = (Map<String, Object>) m.payload().get("fields");
        boolean written = adapters.get(m.targetRole()).updateOrganization(nativeId, toPatch(fields));
        syncState.recordWritten(m.targetRole(), nativeId, fields);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("fields", fields);
        detail.put("purpose", m.payload().get("purpose"));
        detail.put("attempt", attempt);
        audit.record(m.subjectId(), m.targetRole(), nativeId,
                written ? AuditAction.WRITE_APPLIED : AuditAction.WRITE_SKIPPED_UNCHANGED, detail, m.causationId());
    }

    private void retryOrDeadLetter(OutboxMessage m, int attempt, Duration retryAfter, String error) {
        if (retryPolicy.exhausted(attempt)) {
            deadLetter(m, attempt, error + " (gave up after " + attempt + " attempts)");
            return;
        }
        Duration delay = retryPolicy.nextDelay(attempt, retryAfter, random);
        outbox.scheduleRetry(m.id(), attempt, clock.instant().plus(delay), error);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("attempt", attempt);
        detail.put("error", error);
        detail.put("retryAfterHint", retryAfter == null ? null : retryAfter.toString());
        detail.put("nextAttemptIn", delay.toString());
        detail.put("payload", m.payload());
        audit.record(m.subjectId(), m.targetRole(), null, AuditAction.WRITE_RETRY_SCHEDULED, detail, m.causationId());
        log.warn("Outbox {} attempt {} failed ({}); retry in {}", m.id(), attempt, error, delay);
    }

    private void deadLetter(OutboxMessage m, int attempt, String error) {
        outbox.markDead(m.id(), attempt, error);
        long id = deadLetters.insert(m, attempt, error);
        audit.record(m.subjectId(), m.targetRole(), null, AuditAction.DEAD_LETTERED,
                Map.of("deadLetterId", id, "attempts", attempt, "error", error, "payload", m.payload()),
                m.causationId());
        log.error("Outbox {} dead-lettered as {}: {}", m.id(), id, error);
    }

    private static OrganizationPatch toPatch(Map<String, Object> fields) {
        Map<OrganizationField, Object> patch = new EnumMap<>(OrganizationField.class);
        fields.forEach((name, value) -> {
            OrganizationField field = OrganizationField.valueOf(name);
            patch.put(field, switch (field) {
                case lifecycleStage -> LifecycleStage.valueOf((String) value);
                case industry -> Industry.valueOf((String) value);
                case displayName -> value;
            });
        });
        return new OrganizationPatch(patch);
    }
}
