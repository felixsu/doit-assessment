package com.example.cil.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.cil.IntegrationTestBase;
import com.example.cil.fakes.FakeHubSpot;
import com.example.cil.ops.OpsService;
import com.example.cil.port.VendorException;
import com.example.cil.store.AuditAction;
import com.example.cil.store.AuditEntry;
import com.example.cil.store.DeadLetter;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Vendor failures: rate limits, outages, retry, dead letter and replay. */
class VendorFailureTest extends IntegrationTestBase {

    @Autowired
    OpsService ops;

    @Test
    @DisplayName("HubSpot 429 with Retry-After: the write waits at least that long, then succeeds")
    void rateLimitThenSuccess() {
        seedAcme();
        winAcmeDeal();
        HUBSPOT.failNext(FakeHubSpot.rateLimited("PATCH", 2));

        salesforceListener.onChangeEvent(cdcEvent("006ACME", "005SALESREP"));
        drain();

        assertThat(HUBSPOT.company("101")).containsEntry("lifecyclestage", "salesqualifiedlead");
        AuditEntry retry = audit.byAction(AuditAction.WRITE_RETRY_SCHEDULED, 1).getFirst();
        assertThat(retry.detail()).containsEntry("retryAfterHint", "PT2S").containsEntry("attempt", 1);
        assertThat(retry.detail().get("error").toString()).contains("429");

        CLOCK.advance(Duration.ofSeconds(1));
        drain();
        assertThat(HUBSPOT.company("101")).containsEntry("lifecyclestage", "salesqualifiedlead"); // still waiting

        CLOCK.advance(Duration.ofSeconds(1));
        drain();
        assertThat(HUBSPOT.company("101")).containsEntry("lifecyclestage", "customer");
        assertThat(HUBSPOT.requests("PATCH", "/crm/v3/objects/companies/101")).hasSize(2);
        assertThat(audit.byAction(AuditAction.WRITE_APPLIED, 1).getFirst().detail()).containsEntry("attempt", 2);
    }

    @Test
    @DisplayName("HubSpot 429 without Retry-After falls back to exponential backoff")
    void rateLimitWithoutHintUsesBackoff() {
        seedAcme();
        winAcmeDeal();
        HUBSPOT.failNext(FakeHubSpot.rateLimited("PATCH", null));

        salesforceListener.onChangeEvent(cdcEvent("006ACME", "005SALESREP"));
        drain();
        CLOCK.advance(Duration.ofSeconds(1)); // first backoff is 0.5-1s
        drain();

        assertThat(HUBSPOT.company("101")).containsEntry("lifecyclestage", "customer");
    }

    @Test
    @DisplayName("A persistent outage dead-letters after max attempts, is visible to operators, and replays")
    void outageDeadLettersThenReplays() {
        seedAcme();
        winAcmeDeal();
        HUBSPOT.failAlways(FakeHubSpot.serverError("PATCH"));

        salesforceListener.onChangeEvent(cdcEvent("006ACME", "005SALESREP"));
        for (int i = 0; i < 10; i++) {
            drain();
            CLOCK.advance(Duration.ofMinutes(15));
        }

        assertThat(ops.deadLetters()).hasSize(1);
        DeadLetter dl = ops.deadLetters().getFirst();
        assertThat(dl.attempts()).isEqualTo(8);
        assertThat(dl.error()).contains("502").contains("gave up after 8 attempts");
        assertThat(ops.summary().openDeadLetters()).isEqualTo(1);
        assertThat(audit.byAction(AuditAction.WRITE_RETRY_SCHEDULED, 20)).hasSize(7);
        assertThat(HUBSPOT.company("101")).containsEntry("lifecyclestage", "salesqualifiedlead");

        HUBSPOT.stopFailing();
        assertThat(ops.replay(dl.id())).isTrue();
        drain();

        assertThat(HUBSPOT.company("101")).containsEntry("lifecyclestage", "customer");
        assertThat(ops.summary().openDeadLetters()).isZero();
        assertThat(actions()).containsSubsequence(AuditAction.DEAD_LETTERED, AuditAction.REPLAY_REQUESTED,
                AuditAction.WRITE_APPLIED);
    }

    @Test
    @DisplayName("Vendor failure during inbound processing rolls everything back, so redelivery is processed cleanly")
    void inboundFailureRollsBackForRedelivery() {
        seedAcme();
        winAcmeDeal();
        HUBSPOT.failNext(FakeHubSpot.rateLimited("POST", 1)); // the company search by domain
        String event = cdcEvent("006ACME", "005SALESREP");

        assertThatThrownBy(() -> salesforceListener.onChangeEvent(event))
                .isInstanceOf(VendorException.RateLimited.class);
        assertThat(count("select count(*) from organization")).isZero();
        assertThat(count("select count(*) from processed_message")).isZero();

        salesforceListener.onChangeEvent(event); // the vendor redelivers
        drain();

        assertThat(HUBSPOT.company("101")).containsEntry("lifecyclestage", "customer");
        assertThat(actions()).doesNotContain(AuditAction.DUPLICATE_IGNORED);
    }
}
