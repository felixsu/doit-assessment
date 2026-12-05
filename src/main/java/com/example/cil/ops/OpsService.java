package com.example.cil.ops;

import com.example.cil.canonical.Deal;
import com.example.cil.canonical.Organization;
import com.example.cil.canonical.OrganizationId;
import com.example.cil.canonical.MatchingKeys;
import com.example.cil.store.AmbiguousMatch;
import com.example.cil.store.AmbiguousMatchStore;
import com.example.cil.store.AuditAction;
import com.example.cil.store.AuditEntry;
import com.example.cil.store.AuditLog;
import com.example.cil.store.DeadLetter;
import com.example.cil.store.DeadLetterStore;
import com.example.cil.store.DealStore;
import com.example.cil.store.EventStore;
import com.example.cil.store.OrganizationStore;
import com.example.cil.store.OutboxMessage;
import com.example.cil.store.OutboxStore;
import com.example.cil.store.PublishedEvent;
import com.example.cil.store.SyncStateStore;
import com.example.cil.store.XrefStore;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** What an operator needs to diagnose a record without reading code. */
@Service
public class OpsService {
    private final AuditLog audit;
    private final OrganizationStore organizations;
    private final DealStore deals;
    private final XrefStore xref;
    private final SyncStateStore syncState;
    private final OutboxStore outbox;
    private final EventStore events;
    private final DeadLetterStore deadLetters;
    private final AmbiguousMatchStore ambiguous;

    public OpsService(AuditLog audit, OrganizationStore organizations, DealStore deals, XrefStore xref,
                      SyncStateStore syncState, OutboxStore outbox, EventStore events, DeadLetterStore deadLetters,
                      AmbiguousMatchStore ambiguous) {
        this.audit = audit;
        this.organizations = organizations;
        this.deals = deals;
        this.xref = xref;
        this.syncState = syncState;
        this.outbox = outbox;
        this.events = events;
        this.deadLetters = deadLetters;
        this.ambiguous = ambiguous;
    }

    public record Summary(Map<OutboxMessage.Status, Long> outbox, long retrying, long openDeadLetters,
                          long openAmbiguousMatches, Map<AuditAction, Long> last24h,
                          List<PublishedEvent> recentEvents, List<AuditEntry> recentAudit,
                          List<Organization> organizations) {
    }

    public record LinkView(String role, String system, String nativeId, String matchRule,
                           Map<String, Object> lastWritten) {
    }

    public record RecordHistory(Organization organization, List<LinkView> links, List<Deal> deals,
                                List<AuditEntry> history, List<PublishedEvent> events) {
    }

    public Summary summary() {
        return new Summary(outbox.countByStatus(), outbox.pendingWithRetries(), deadLetters.openCount(),
                ambiguous.open().size(), audit.countsSince(Duration.ofHours(24)), events.recent(10),
                audit.recent(25), organizations.all(50));
    }

    /** Looks a record up by canonical id or by domain. */
    public Optional<RecordHistory> history(String idOrDomain) {
        Optional<Organization> org;
        if (idOrDomain.startsWith("urn:cil:org:")) {
            try {
                org = organizations.find(new OrganizationId(idOrDomain));
            } catch (IllegalArgumentException e) {
                org = Optional.empty();
            }
        } else {
            String key = MatchingKeys.domain(idOrDomain);
            org = key == null ? Optional.empty() : organizations.findByDomain(key);
        }
        return org.map(o -> new RecordHistory(o,
                xref.linksOf(o.id().value()).stream()
                        .map(l -> new LinkView(l.role().name(), l.systemName(), l.nativeId(), l.matchRule(),
                                syncState.lastWritten(l.role(), l.nativeId())))
                        .toList(),
                deals.ofOrganization(o.id()),
                audit.history(o.id().value()),
                events.ofSubject(o.id().value())));
    }

    public List<DeadLetter> deadLetters() {
        return deadLetters.all(100);
    }

    public List<AmbiguousMatch> ambiguousMatches() {
        return ambiguous.open();
    }

    public List<AuditEntry> rejectedChanges() {
        return java.util.stream.Stream.concat(
                        audit.byAction(AuditAction.FIELD_CHANGE_REJECTED, 50).stream(),
                        audit.byAction(AuditAction.LIFECYCLE_CONFLICT, 50).stream())
                .sorted(java.util.Comparator.comparingLong(AuditEntry::id).reversed())
                .toList();
    }

    /** Re-enqueues a dead-lettered message. For the engineering on-call; not exposed in the dashboard. */
    @Transactional
    public boolean replay(long deadLetterId) {
        Optional<DeadLetter> dl = deadLetters.find(deadLetterId).filter(d -> d.replayedAt() == null);
        if (dl.isEmpty()) {
            return false;
        }
        outbox.resetForReplay(dl.get().outboxId());
        deadLetters.markReplayed(deadLetterId);
        audit.record(dl.get().subjectId(), null, null, AuditAction.REPLAY_REQUESTED,
                Map.of("deadLetterId", deadLetterId, "outboxId", dl.get().outboxId()), null);
        return true;
    }
}
