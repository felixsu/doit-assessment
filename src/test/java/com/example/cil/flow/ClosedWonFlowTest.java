package com.example.cil.flow;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.cil.IntegrationTestBase;
import com.example.cil.canonical.DealStage;
import com.example.cil.canonical.LifecycleStage;
import com.example.cil.canonical.Organization;
import com.example.cil.store.AuditAction;
import com.example.cil.store.EventStore;
import com.example.cil.store.OrganizationStore;
import com.example.cil.store.PublishedEvent;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The end-to-end flow: an Opportunity is won in Salesforce, HubSpot's company becomes a customer. */
class ClosedWonFlowTest extends IntegrationTestBase {

    @Autowired
    OrganizationStore organizations;
    @Autowired
    EventStore events;

    @Test
    @DisplayName("Happy path: closed-won makes the matching HubSpot company a customer and publishes events")
    void closedWonUpdatesHubSpotAndPublishes() {
        seedAcme();
        winAcmeDeal();

        int processed = salesforceListener.onChangeEvent(cdcEvent("006ACME", "005SALESREP"));
        drain();

        assertThat(processed).isEqualTo(1);
        assertThat(HUBSPOT.company("101")).containsEntry("lifecyclestage", "customer");
        assertThat(HUBSPOT.requests("PATCH", "/crm/v3/objects/companies/101")).hasSize(1);

        Organization org = organizations.findByDomain("acme.com").orElseThrow();
        assertThat(org.lifecycleStage()).isEqualTo(LifecycleStage.Customer);
        assertThat(org.hasPurchased()).isTrue();
        assertThat(org.displayName()).isEqualTo("Acme Corp"); // the sales system's name: Sales owns it
        assertThat(org.id().value()).startsWith("urn:cil:org:");

        List<PublishedEvent> published = events.ofSubject(org.id().value());
        assertThat(published).extracting(PublishedEvent::type)
                .containsExactly("OrganizationLifecycleChanged", "DealWon");
        assertThat(published.getFirst().envelope()).containsEntry("schemaVersion", "1.0");
        assertThat(published.getFirst().envelope().get("data").toString())
                .contains("from=Prospect", "to=Customer", "reason=DealWon");
        // Vendor ids never appear in the canonical event, as any value.
        for (PublishedEvent e : published) {
            assertThat(allValues(e.envelope())).doesNotContain("001ACME", "006ACME", "101")
                    .noneMatch(v -> v.contains("ACME") || v.contains("SALES:") || v.contains("MARKETING:"));
        }

        assertThat(actions()).containsSubsequence(
                AuditAction.ORGANIZATION_CREATED, AuditAction.IDENTITY_LINKED, AuditAction.DEAL_UPDATED,
                AuditAction.LIFECYCLE_CHANGED, AuditAction.WRITE_APPLIED);
    }

    private static List<String> allValues(Object node) {
        List<String> out = new java.util.ArrayList<>();
        if (node instanceof java.util.Map<?, ?> m) {
            m.values().forEach(v -> out.addAll(allValues(v)));
        } else if (node instanceof java.util.Collection<?> c) {
            c.forEach(v -> out.addAll(allValues(v)));
        } else if (node != null) {
            out.add(node.toString());
        }
        return out;
    }

    @Test
    @DisplayName("Duplicate delivery: the same change event twice gives one write and one event")
    void duplicateDeliveryIsANoOp() {
        seedAcme();
        winAcmeDeal();
        String event = cdcEvent("006ACME", "005SALESREP");

        salesforceListener.onChangeEvent(event);
        drain();
        salesforceListener.onChangeEvent(event);
        drain();

        assertThat(HUBSPOT.requests("PATCH", "/crm/v3/objects/companies/101")).hasSize(1);
        assertThat(events.ofType("OrganizationLifecycleChanged")).hasSize(1);
        assertThat(events.ofType("DealWon")).hasSize(1);
        assertThat(count("select count(*) from organization")).isEqualTo(1);
        assertThat(count("select count(*) from deal")).isEqualTo(1);
        assertThat(actions()).contains(AuditAction.DUPLICATE_IGNORED);
        // The operator sees the duplicate on the organization's timeline, starting from the first change.
        String orgId = organizations.findByDomain("acme.com").orElseThrow().id().value();
        assertThat(audit.history(orgId)).extracting(e -> e.action())
                .startsWith(AuditAction.CHANGE_RECEIVED)
                .contains(AuditAction.DUPLICATE_IGNORED, AuditAction.WRITE_APPLIED);
    }

    @Test
    @DisplayName("A later event for an already-won deal changes nothing in HubSpot")
    void replayedDifferentEventDoesNotDoubleApply() {
        seedAcme();
        winAcmeDeal();
        salesforceListener.onChangeEvent(cdcEvent("006ACME", "005SALESREP"));
        drain();

        salesforceListener.onChangeEvent(cdcEvent("006ACME", "005SALESREP")); // new version, same state
        drain();

        assertThat(HUBSPOT.requests("PATCH", "/crm/v3/objects/companies/101")).hasSize(1);
        assertThat(events.ofType("OrganizationLifecycleChanged")).hasSize(1);
        assertThat(actions()).contains(AuditAction.LIFECYCLE_UNCHANGED);
    }

    @Test
    @DisplayName("Out-of-order delivery: an older change arriving late is dropped as stale")
    void staleEventIsDropped() {
        seedAcme();
        winAcmeDeal();
        salesforceListener.onChangeEvent(cdcEvent("006ACME", "005SALESREP", 2_000_000_000_000L));
        salesforceListener.onChangeEvent(cdcEvent("006ACME", "005SALESREP", 1_000_000_000_000L));

        assertThat(actions()).contains(AuditAction.STALE_DROPPED);
        assertThat(count("select count(*) from processed_message")).isEqualTo(2);
    }

    @Test
    @DisplayName("Echo guard: a change committed by the PBC's own integration user is ignored")
    void ownSalesforceWriteIsIgnored() {
        seedAcme();
        winAcmeDeal();

        int processed = salesforceListener.onChangeEvent(cdcEvent("006ACME", "005PBCINTEGRATION"));

        assertThat(processed).isZero();
        assertThat(count("select count(*) from organization")).isZero();
        assertThat(actions()).containsExactly(AuditAction.ECHO_IGNORED);
    }

    @Test
    @DisplayName("Unknown Salesforce stage: Unmapped, raw value kept, outcome from the won flag, gap audited")
    void unknownStageMapsToUnmapped() {
        seedAcme();
        SALESFORCE.putOpportunity("006ACME", "001ACME", "Signed - Awaiting PO", true, true);

        salesforceListener.onChangeEvent(cdcEvent("006ACME", "005SALESREP"));
        drain();

        var deal = jdbc.sql("select stage, extensions::text as ext from deal").query((rs, i) ->
                List.of(rs.getString("stage"), rs.getString("ext"))).single();
        assertThat(deal.get(0)).isEqualTo(DealStage.Unmapped.name());
        assertThat(deal.get(1)).contains("crm.salesforce", "Signed - Awaiting PO");
        assertThat(HUBSPOT.company("101")).containsEntry("lifecyclestage", "customer");
        assertThat(actions()).contains(AuditAction.MAPPING_GAP);
    }

    @Test
    @DisplayName("Losing the only open deal moves Opportunity back to SalesQualified, clearing HubSpot first")
    void lostDealFallsBackToSalesQualified() {
        seedAcme();
        salesforceListener.onChangeEvent(cdcEvent("006ACME", "005SALESREP")); // open deal -> Opportunity
        drain();
        assertThat(HUBSPOT.company("101")).containsEntry("lifecyclestage", "opportunity");

        SALESFORCE.putOpportunity("006ACME", "001ACME", "Closed Lost", true, false);
        salesforceListener.onChangeEvent(cdcEvent("006ACME", "005SALESREP"));
        drain();

        assertThat(organizations.findByDomain("acme.com").orElseThrow().lifecycleStage())
                .isEqualTo(LifecycleStage.SalesQualified);
        // HubSpot refuses a backward move unless the stage is cleared first; the adapter does that.
        assertThat(HUBSPOT.company("101")).containsEntry("lifecyclestage", "salesqualifiedlead");
        assertThat(events.ofType("DealLost")).hasSize(1);
    }
}
