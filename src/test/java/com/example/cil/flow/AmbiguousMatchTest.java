package com.example.cil.flow;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.cil.IntegrationTestBase;
import com.example.cil.canonical.LifecycleStage;
import com.example.cil.ops.OpsService;
import com.example.cil.store.AmbiguousMatch;
import com.example.cil.store.AuditAction;
import com.example.cil.store.OrganizationStore;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class AmbiguousMatchTest extends IntegrationTestBase {

    @Autowired
    OpsService ops;
    @Autowired
    OrganizationStore organizations;

    @Test
    @DisplayName("Two HubSpot companies share the domain: never auto-merged, parked for review, no HubSpot write")
    void ambiguousMatchIsParked() {
        SALESFORCE.putAccount("001INIT", "Initech", "initech.com", "Consulting");
        SALESFORCE.putOpportunity("006INIT", "001INIT", "Closed Won", true, true);
        HUBSPOT.putCompany("201", "Initech", "initech.com", null, "lead");
        HUBSPOT.putCompany("202", "Initech Holdings", "initech.com", null, "lead");

        salesforceListener.onChangeEvent(cdcEvent("006INIT", "005SALESREP"));
        drain();

        assertThat(organizations.findByDomain("initech.com").orElseThrow().lifecycleStage())
                .isEqualTo(LifecycleStage.Customer);
        AmbiguousMatch parked = ops.ambiguousMatches().getFirst();
        assertThat(parked.candidateIds()).containsExactly("201", "202");
        assertThat(parked.matchKey()).isEqualTo("domain:initech.com");
        assertThat(HUBSPOT.requests("PATCH", "/crm/v3/objects/companies")).isEmpty();
        assertThat(actions()).contains(AuditAction.AMBIGUOUS_MATCH);
        assertThat(ops.summary().openAmbiguousMatches()).isEqualTo(1);
    }

    @Test
    @DisplayName("No HubSpot company with the domain: the organization exists, nothing is written, gap audited")
    void noCounterpart() {
        SALESFORCE.putAccount("001SOLO", "Solo Ltd", "solo.io", "Retail");
        SALESFORCE.putOpportunity("006SOLO", "001SOLO", "Closed Won", true, true);

        salesforceListener.onChangeEvent(cdcEvent("006SOLO", "005SALESREP"));
        drain();

        assertThat(actions()).contains(AuditAction.NO_COUNTERPART);
        assertThat(HUBSPOT.requests("PATCH", "/")).isEmpty();
    }
}
