package com.example.cil.flow;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.cil.IntegrationTestBase;
import com.example.cil.canonical.Industry;
import com.example.cil.store.AuditAction;
import com.example.cil.store.AuditEntry;
import com.example.cil.store.OrganizationStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Conflicting edits made by people in HubSpot after the closed-won flow. */
class ConflictTest extends IntegrationTestBase {

    @Autowired
    OrganizationStore organizations;

    @BeforeEach
    void acmeIsACustomer() {
        seedAcme();
        winAcmeDeal();
        salesforceListener.onChangeEvent(cdcEvent("006ACME", "005SALESREP"));
        drain();
        HUBSPOT.reset();
        HUBSPOT.putCompany("101", "Acme", "acme.com", "COMPUTER_SOFTWARE", "customer");
    }

    @Test
    @DisplayName("Manual lifecycle edit in HubSpot is overridden by the derived value and audited")
    void manualLifecycleEditIsRestored() {
        HUBSPOT.editInUi("101", "lifecyclestage", "lead");

        hubspotListener.onWebhook(webhook("101", "lifecyclestage", "lead", "CRM_UI", "userId:9001", 1_000));
        drain();

        assertThat(HUBSPOT.company("101")).containsEntry("lifecyclestage", "customer");
        AuditEntry conflict = audit.byAction(AuditAction.LIFECYCLE_CONFLICT, 1).getFirst();
        assertThat(conflict.detail()).containsEntry("requested", "lead").containsEntry("kept", "Customer")
                .containsEntry("changedBy", "CRM_UI userId:9001");
        assertThat(audit.byAction(AuditAction.WRITE_APPLIED, 1).getFirst().detail())
                .containsEntry("purpose", "restore");
    }

    @Test
    @DisplayName("The webhook caused by the PBC's own restore is recognised as an echo, so there is no loop")
    void restoreEchoIsIgnored() {
        HUBSPOT.editInUi("101", "lifecyclestage", "lead");
        hubspotListener.onWebhook(webhook("101", "lifecyclestage", "lead", "CRM_UI", "userId:9001", 1_000));
        drain();
        int patchesAfterRestore = HUBSPOT.requests("PATCH", "/crm/v3/objects/companies/101").size();

        // Echo identified by the source app id in the webhook (first line of defence).
        hubspotListener.onWebhook(webhook("101", "lifecyclestage", "customer", "INTEGRATION", "4242", 2_000));
        // Echo without a usable source: recognised because it equals the value the PBC last wrote.
        hubspotListener.onWebhook(webhook("101", "lifecyclestage", "customer", "API", "other-app", 3_000));
        drain();

        assertThat(HUBSPOT.requests("PATCH", "/crm/v3/objects/companies/101")).hasSize(patchesAfterRestore);
        assertThat(audit.byAction(AuditAction.ECHO_IGNORED, 10)).hasSize(2);
        assertThat(audit.byAction(AuditAction.LIFECYCLE_CONFLICT, 10)).hasSize(1);
    }

    @Test
    @DisplayName("Industry edited in HubSpot is rejected because Sales owns it after handover, then restored")
    void industryEditRejectedByOwnership() {
        HUBSPOT.editInUi("101", "industry", "RETAIL");

        hubspotListener.onWebhook(webhook("101", "industry", "RETAIL", "CRM_UI", "userId:9001", 1_000));
        drain();

        assertThat(organizations.findByDomain("acme.com").orElseThrow().industry()).isEqualTo(Industry.Technology);
        AuditEntry rejected = audit.byAction(AuditAction.FIELD_CHANGE_REJECTED, 1).getFirst();
        assertThat(rejected.detail()).containsEntry("attempted", "RETAIL").containsEntry("kept", "Technology")
                .containsEntry("owner", "SALES");
        // Lossy restore, documented: HubSpot's original COMPUTER_SOFTWARE comes back as the
        // representative value for canonical Technology.
        assertThat(HUBSPOT.company("101")).containsEntry("industry", "INFORMATION_TECHNOLOGY_AND_SERVICES");
    }

    @Test
    @DisplayName("Edit to a HubSpot company the PBC does not know is ignored and audited, not guessed")
    void unknownCompanyIgnored() {
        hubspotListener.onWebhook(webhook("999", "industry", "RETAIL", "CRM_UI", "userId:9001", 1_000));

        assertThat(actions()).contains(AuditAction.UNKNOWN_RECORD_IGNORED);
    }
}
