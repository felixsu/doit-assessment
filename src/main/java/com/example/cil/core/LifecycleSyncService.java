package com.example.cil.core;

import com.example.cil.canonical.Deal;
import com.example.cil.canonical.DealId;
import com.example.cil.canonical.DealOutcome;
import com.example.cil.canonical.DealStage;
import com.example.cil.canonical.Industry;
import com.example.cil.canonical.LifecycleStage;
import com.example.cil.canonical.Organization;
import com.example.cil.canonical.OrganizationId;
import com.example.cil.port.OrganizationField;
import com.example.cil.port.OrganizationSnapshot;
import com.example.cil.port.SystemRole;
import com.example.cil.port.VendorAdapter;
import com.example.cil.port.VendorChange;
import com.example.cil.port.VendorChange.DealChanged;
import com.example.cil.port.VendorChange.OrganizationFieldEdited;
import com.example.cil.port.VendorMatch;
import com.example.cil.port.VendorRef;
import com.example.cil.store.AmbiguousMatchStore;
import com.example.cil.store.AuditAction;
import com.example.cil.store.AuditLog;
import com.example.cil.store.DealStore;
import com.example.cil.store.LedgerStore;
import com.example.cil.store.OrganizationStore;
import com.example.cil.store.OutboxStore;
import com.example.cil.store.SyncStateStore;
import com.example.cil.store.XrefStore;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Handles inbound changes. Each change is processed in one transaction: idempotency ledger,
 * identity, projection, derivation, audit and outbox commit together or not at all. Vendor
 * writes and events leave through the outbox, never directly from here.
 */
@Service
public class LifecycleSyncService {
    private static final Logger log = LoggerFactory.getLogger(LifecycleSyncService.class);

    private final LedgerStore ledger;
    private final XrefStore xref;
    private final OrganizationStore organizations;
    private final DealStore deals;
    private final SyncStateStore syncState;
    private final OutboxStore outbox;
    private final AuditLog audit;
    private final AmbiguousMatchStore ambiguous;
    private final OwnershipPolicy ownership;
    private final AdapterRegistry adapters;
    private final Clock clock;

    public LifecycleSyncService(LedgerStore ledger, XrefStore xref, OrganizationStore organizations, DealStore deals,
                                SyncStateStore syncState, OutboxStore outbox, AuditLog audit,
                                AmbiguousMatchStore ambiguous, OwnershipPolicy ownership, AdapterRegistry adapters,
                                Clock clock) {
        this.ledger = ledger;
        this.xref = xref;
        this.organizations = organizations;
        this.deals = deals;
        this.syncState = syncState;
        this.outbox = outbox;
        this.audit = audit;
        this.ambiguous = ambiguous;
        this.ownership = ownership;
        this.adapters = adapters;
        this.clock = clock;
    }

    /**
     * Processes one inbound change. It gets an opaque causation id ({@code chg_<uuid>}) that is
     * carried into events and outbox writes; the audit entry CHANGE_RECEIVED ties that id to the
     * vendor record and version, so vendor ids stay out of the published contract.
     */
    @Transactional
    public void handle(VendorChange change) {
        String causation = "chg_" + UUID.randomUUID();
        VendorRef ref = change.subject();
        audit.record(xref.canonicalId(ref.role(), ref.nativeId()).orElse(null), ref.role(), ref.nativeId(),
                AuditAction.CHANGE_RECEIVED, detail("type", change.getClass().getSimpleName(),
                        "sourceVersion", change.sourceVersion(), "changedBy", change.changedBy()), causation);
        switch (change) {
            case DealChanged c -> onDealChanged(c, causation);
            case OrganizationFieldEdited e -> onFieldEdited(e, causation);
        }
    }

    // ---------------------------------------------------------------- closed-won flow

    private void onDealChanged(DealChanged c, String causation) {
        VendorRef dealRef = c.subject();
        if (!ledger.tryRecord(dealRef.role(), dealRef.nativeId(), c.sourceVersion())) {
            audit.record(xref.canonicalId(dealRef.role(), dealRef.nativeId()).orElse(null), dealRef.role(),
                    dealRef.nativeId(), AuditAction.DUPLICATE_IGNORED,
                    Map.of("sourceVersion", c.sourceVersion()), causation);
            log.info("Duplicate delivery ignored: {} {} version {}", dealRef.role(), dealRef.nativeId(),
                    c.sourceVersion());
            return;
        }
        Optional<Long> lastOrder = syncState.lastSourceOrder(dealRef.role(), dealRef.nativeId());
        if (lastOrder.isPresent() && c.sourceOrder() <= lastOrder.get()) {
            audit.record(xref.canonicalId(dealRef.role(), dealRef.nativeId()).orElse(null), dealRef.role(),
                    dealRef.nativeId(), AuditAction.STALE_DROPPED,
                    Map.of("sourceOrder", c.sourceOrder(), "lastProcessedOrder", lastOrder.get()), causation);
            return;
        }
        syncState.recordSourceOrder(dealRef.role(), dealRef.nativeId(), c.sourceOrder());

        OrganizationId orgId = resolveOrganization(c.organizationRef(), c.organization(), causation);
        Organization org = organizations.lock(orgId).orElseThrow();

        DealId dealId = xref.canonicalId(dealRef.role(), dealRef.nativeId()).map(DealId::new).orElseGet(() -> {
            DealId id = DealId.newId();
            xref.link(dealRef.role(), dealRef.nativeId(), id.value(), adapters.get(dealRef.role()).systemName(),
                    "created");
            return id;
        });
        DealOutcome previousOutcome = deals.find(dealId).map(Deal::outcome).orElse(null);
        Deal deal = new Deal(dealId, orgId, c.deal().stage(), c.deal().outcome(), c.deal().extensions());
        deals.upsert(deal);
        audit.record(orgId.value(), dealRef.role(), dealRef.nativeId(), AuditAction.DEAL_UPDATED,
                detail("dealId", dealId.value(), "stage", deal.stage(), "outcome", deal.outcome(),
                        "previousOutcome", previousOutcome, "changedBy", c.changedBy()), causation);
        if (deal.stage() == DealStage.Unmapped) {
            audit.record(orgId.value(), dealRef.role(), dealRef.nativeId(), AuditAction.MAPPING_GAP,
                    detail("field", "Deal.stage", "extensions", deal.extensions(),
                            "note", "Unknown vendor stage; outcome taken from the vendor's closed/won flags"),
                    causation);
        }

        Organization refreshed = applyOwnerFields(org, c.organizationRef(), c.organization(), causation);

        List<DealOutcome> outcomes = deals.ofOrganization(orgId).stream().map(Deal::outcome).toList();
        LifecycleDeriver.Derivation derived = LifecycleDeriver.derive(refreshed.lifecycleStage(), outcomes);
        boolean purchased = LifecycleDeriver.hasPurchased(outcomes);
        boolean stageChanged = derived.stage() != refreshed.lifecycleStage();

        Organization next = refreshed;
        if (stageChanged || purchased != refreshed.hasPurchased() || !refreshed.equals(org)) {
            next = new Organization(orgId, refreshed.displayName(), refreshed.primaryDomain(), refreshed.industry(),
                    derived.stage(), purchased, refreshed.extensions(), org.version() + 1);
            organizations.update(next);
        }

        if (stageChanged) {
            audit.record(orgId.value(), null, null, AuditAction.LIFECYCLE_CHANGED,
                    detail("from", org.lifecycleStage(), "to", derived.stage(), "reason", derived.reason(),
                            "dealId", dealId.value()), causation);
            pushToOtherSystems(next, SystemRole.SALES,
                    Map.of(OrganizationField.lifecycleStage.name(), derived.stage().name()), causation);
            outbox.enqueueEvent(orgId.value(), Events.envelope(Events.ORGANIZATION_LIFECYCLE_CHANGED, orgId.value(),
                    next.version(), clock.instant(), causation,
                    detail("from", org.lifecycleStage().name(), "to", derived.stage().name(),
                            "reason", derived.reason(), "dealId", dealId.value())), causation);
        } else {
            audit.record(orgId.value(), null, null, AuditAction.LIFECYCLE_UNCHANGED,
                    detail("stage", derived.stage(), "reason", derived.reason()), causation);
        }

        if (previousOutcome != deal.outcome() && deal.outcome() != DealOutcome.Open) {
            String type = deal.outcome() == DealOutcome.Won ? Events.DEAL_WON : Events.DEAL_LOST;
            outbox.enqueueEvent(orgId.value(), Events.envelope(type, orgId.value(), next.version(), clock.instant(),
                    causation, detail("dealId", dealId.value(), "organizationId", orgId.value(),
                            "stage", deal.stage().name())), causation);
        }
    }

    /**
     * Finds or creates the canonical Organization for a sales-system record, then links its
     * counterpart in every other system by domain.
     */
    private OrganizationId resolveOrganization(VendorRef ref, OrganizationSnapshot snapshot, String causation) {
        VendorAdapter source = adapters.get(ref.role());
        Optional<String> known = xref.canonicalId(ref.role(), ref.nativeId());
        OrganizationId id;
        if (known.isPresent()) {
            id = new OrganizationId(known.get());
        } else {
            String domain = snapshot.primaryDomain();
            Optional<Organization> byDomain = domain == null ? Optional.empty() : organizations.findByDomain(domain);
            if (byDomain.isPresent()) {
                id = byDomain.get().id();
                xref.link(ref.role(), ref.nativeId(), id.value(), source.systemName(), "domain-match");
                audit.record(id.value(), ref.role(), ref.nativeId(), AuditAction.IDENTITY_LINKED,
                        detail("rule", "domain-match", "domain", domain), causation);
            } else {
                id = OrganizationId.newId();
                organizations.insert(new Organization(id, snapshot.displayName(), domain, snapshot.industry(),
                        LifecycleStage.Prospect, false, snapshot.extensions(), 1));
                xref.link(ref.role(), ref.nativeId(), id.value(), source.systemName(), "created");
                audit.record(id.value(), ref.role(), ref.nativeId(), AuditAction.ORGANIZATION_CREATED,
                        detail("displayName", snapshot.displayName(), "domain", domain), causation);
            }
        }
        for (VendorAdapter other : adapters.others(ref.role())) {
            if (xref.nativeId(id.value(), other.role()).isEmpty()) {
                linkCounterpart(id, ref, snapshot.primaryDomain(), other, causation);
            }
        }
        return id;
    }

    private void linkCounterpart(OrganizationId id, VendorRef source, String domain, VendorAdapter other,
                                 String causation) {
        if (domain == null) {
            audit.record(id.value(), other.role(), null, AuditAction.NO_COUNTERPART,
                    detail("reason", "no usable domain to match on"), causation);
            return;
        }
        List<String> candidates = other.findOrganizationsByDomain(domain).stream()
                .map(VendorMatch::nativeId)
                .filter(nativeId -> xref.canonicalId(other.role(), nativeId).map(id.value()::equals).orElse(true))
                .toList();
        switch (IdentityMatcher.match(candidates)) {
            case IdentityMatcher.None none -> audit.record(id.value(), other.role(), null, AuditAction.NO_COUNTERPART,
                    detail("domain", domain, "system", other.systemName()), causation);
            case IdentityMatcher.One one -> {
                xref.link(other.role(), one.id(), id.value(), other.systemName(), "domain-match");
                audit.record(id.value(), other.role(), one.id(), AuditAction.IDENTITY_LINKED,
                        detail("rule", "domain-match", "domain", domain), causation);
            }
            case IdentityMatcher.Ambiguous amb -> {
                ambiguous.park(id.value(), source.role(), source.nativeId(), other.role(), "domain:" + domain,
                        amb.candidates());
                audit.record(id.value(), other.role(), null, AuditAction.AMBIGUOUS_MATCH,
                        detail("domain", domain, "system", other.systemName(), "candidates", amb.candidates(),
                                "effect", "not linked, no write to " + other.systemName() + " until resolved"),
                        causation);
            }
        }
    }

    /**
     * The sales system owns these fields after handover, so its current values are applied
     * (DESIGN.md section 2, rule 2) and pushed to the other systems.
     */
    private Organization applyOwnerFields(Organization org, VendorRef ref, OrganizationSnapshot snapshot,
                                          String causation) {
        boolean linkedToSales = xref.nativeId(org.id().value(), SystemRole.SALES).isPresent();
        Map<String, Object> changed = new LinkedHashMap<>();
        String name = org.displayName();
        Industry industry = org.industry();
        if (owns(ref.role(), OrganizationField.displayName, linkedToSales) && snapshot.displayName() != null
                && !snapshot.displayName().equals(name)) {
            name = snapshot.displayName();
            changed.put(OrganizationField.displayName.name(), name);
        }
        if (owns(ref.role(), OrganizationField.industry, linkedToSales) && snapshot.industry() != null
                && snapshot.industry() != industry) {
            industry = snapshot.industry();
            changed.put(OrganizationField.industry.name(), industry.name());
        }
        if (changed.isEmpty()) {
            return org;
        }
        audit.record(org.id().value(), ref.role(), ref.nativeId(), AuditAction.FIELD_CHANGE_APPLIED,
                detail("fields", changed, "owner", ref.role()), causation);
        Organization updated = new Organization(org.id(), name, org.primaryDomain(), industry, org.lifecycleStage(),
                org.hasPurchased(), org.extensions(), org.version());
        pushToOtherSystems(updated, ref.role(), changed, causation);
        return updated;
    }

    private boolean owns(SystemRole role, OrganizationField field, boolean linkedToSales) {
        return ownership.ownerOf(field, linkedToSales).map(role::equals).orElse(false);
    }

    // ---------------------------------------------------------------- edits made in a vendor UI

    private void onFieldEdited(OrganizationFieldEdited e, String causation) {
        VendorRef ref = e.subject();
        Optional<String> canonical = xref.canonicalId(ref.role(), ref.nativeId());
        if (!ledger.tryRecord(ref.role(), ref.nativeId(), e.sourceVersion())) {
            audit.record(canonical.orElse(null), ref.role(), ref.nativeId(), AuditAction.DUPLICATE_IGNORED,
                    Map.of("sourceVersion", e.sourceVersion()), causation);
            return;
        }
        if (canonical.isEmpty()) {
            audit.record(null, ref.role(), ref.nativeId(), AuditAction.UNKNOWN_RECORD_IGNORED,
                    detail("field", e.field(), "value", e.rawValue(),
                            "note", "record not linked to a canonical Organization"), causation);
            return;
        }
        Organization org = organizations.lock(new OrganizationId(canonical.get())).orElseThrow();
        String current = currentValue(org, e.field());
        String requested = e.value() == null ? null : e.value().toString();

        if (Objects.equals(requested, current)) {
            Object lastWritten = syncState.lastWritten(ref.role(), ref.nativeId()).get(e.field().name());
            AuditAction action = Objects.equals(lastWritten, requested)
                    ? AuditAction.ECHO_IGNORED : AuditAction.LIFECYCLE_UNCHANGED;
            audit.record(org.id().value(), ref.role(), ref.nativeId(), action,
                    detail("field", e.field(), "value", e.rawValue(), "changedBy", e.changedBy()), causation);
            return;
        }

        boolean linkedToSales = xref.nativeId(org.id().value(), SystemRole.SALES).isPresent();
        Optional<SystemRole> owner = ownership.ownerOf(e.field(), linkedToSales);
        if (owner.isEmpty()) {
            // Derived field (Lifecycle Stage): a manual edit is a request. The facts win.
            audit.record(org.id().value(), ref.role(), ref.nativeId(), AuditAction.LIFECYCLE_CONFLICT,
                    detail("field", e.field(), "requested", e.rawValue(), "requestedCanonical", requested,
                            "kept", current, "changedBy", e.changedBy(),
                            "reason", "Lifecycle Stage is derived from facts; manual edits are requests",
                            "action", "restored derived value; raised for RevOps review"), causation);
            restore(org, ref.role(), e.field(), current, causation);
        } else if (owner.get() != ref.role()) {
            audit.record(org.id().value(), ref.role(), ref.nativeId(), AuditAction.FIELD_CHANGE_REJECTED,
                    detail("field", e.field(), "attempted", e.rawValue(), "kept", current,
                            "owner", owner.get(), "changedBy", e.changedBy(),
                            "reason", "Organization." + e.field() + " is owned by the " + owner.get()
                                    + " system (rule " + ownership.ruleOf(e.field()) + ")"), causation);
            if (current != null) {
                restore(org, ref.role(), e.field(), current, causation);
            }
        } else {
            Organization updated = withField(org, e.field(), e.value());
            organizations.update(updated);
            audit.record(org.id().value(), ref.role(), ref.nativeId(), AuditAction.FIELD_CHANGE_APPLIED,
                    detail("field", e.field(), "from", current, "to", requested, "owner", owner.get(),
                            "changedBy", e.changedBy()), causation);
            pushToOtherSystems(updated, ref.role(), Map.of(e.field().name(), requested), causation);
        }
    }

    private void restore(Organization org, SystemRole target, OrganizationField field, String value,
                         String causation) {
        outbox.enqueueVendorWrite(org.id().value(), target,
                writePayload(org.id(), Map.of(field.name(), value), "restore"), causation);
    }

    /**
     * Sends changed values to every other linked system. A derived value (Lifecycle Stage) goes
     * to every system; an owned value does not go back to the system it came from.
     */
    private void pushToOtherSystems(Organization org, SystemRole source, Map<String, Object> fields,
                                    String causation) {
        boolean derived = fields.containsKey(OrganizationField.lifecycleStage.name());
        for (SystemRole role : SystemRole.values()) {
            if (!derived && role == source) {
                continue;
            }
            if (derived && role == SystemRole.SALES) {
                continue; // Cut from the slice: writing lifecycle to a Salesforce custom field (README).
            }
            if (xref.nativeId(org.id().value(), role).isPresent()) {
                outbox.enqueueVendorWrite(org.id().value(), role, writePayload(org.id(), fields, "sync"), causation);
            }
        }
    }

    private static Map<String, Object> writePayload(OrganizationId id, Map<String, Object> fields, String purpose) {
        return Map.of("organizationId", id.value(), "fields", fields, "purpose", purpose);
    }

    private static String currentValue(Organization org, OrganizationField field) {
        Object v = switch (field) {
            case displayName -> org.displayName();
            case industry -> org.industry();
            case lifecycleStage -> org.lifecycleStage();
        };
        return v == null ? null : v.toString();
    }

    private static Organization withField(Organization o, OrganizationField field, Object value) {
        return switch (field) {
            case displayName -> new Organization(o.id(), (String) value, o.primaryDomain(), o.industry(),
                    o.lifecycleStage(), o.hasPurchased(), o.extensions(), o.version() + 1);
            case industry -> new Organization(o.id(), o.displayName(), o.primaryDomain(), (Industry) value,
                    o.lifecycleStage(), o.hasPurchased(), o.extensions(), o.version() + 1);
            case lifecycleStage -> throw new IllegalStateException("Lifecycle Stage is derived, never set");
        };
    }

    /** Builds an ordered detail map that tolerates null values. */
    private static Map<String, Object> detail(Object... keyValues) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            Object v = keyValues[i + 1];
            m.put((String) keyValues[i], v instanceof Enum<?> en ? en.name() : v);
        }
        return m;
    }
}
