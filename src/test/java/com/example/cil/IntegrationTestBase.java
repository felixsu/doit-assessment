package com.example.cil;

import com.example.cil.adapter.hubspot.HubSpotWebhookListener;
import com.example.cil.adapter.salesforce.SalesforceChangeListener;
import com.example.cil.dispatch.OutboxDispatcher;
import com.example.cil.fakes.FakeHubSpot;
import com.example.cil.fakes.FakeSalesforce;
import com.example.cil.store.AuditAction;
import com.example.cil.store.AuditEntry;
import com.example.cil.store.AuditLog;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

/**
 * Full application against real Postgres (Testcontainers) and in-process fake vendor APIs.
 * The outbox scheduler is off: tests drive delivery with {@link #drain()} and move a
 * {@link MutableClock} instead of sleeping.
 */
@SpringBootTest(properties = {"cil.dispatcher.enabled=false", "cil.salesforce.timeout=2s", "cil.hubspot.timeout=2s"})
@Import(IntegrationTestBase.TestClockConfig.class)
public abstract class IntegrationTestBase {
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    protected static final FakeSalesforce SALESFORCE = new FakeSalesforce();
    protected static final FakeHubSpot HUBSPOT = new FakeHubSpot();
    protected static final MutableClock CLOCK = new MutableClock(Instant.parse("2026-12-05T09:00:00Z"));
    private static final AtomicLong COMMIT_TS = new AtomicLong(1_764_900_000_000L);

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("cil.salesforce.base-url", SALESFORCE::baseUrl);
        registry.add("cil.hubspot.base-url", HUBSPOT::baseUrl);
    }

    @TestConfiguration
    static class TestClockConfig {
        @Bean
        @Primary
        MutableClock testClock() {
            return CLOCK;
        }
    }

    @Autowired
    protected SalesforceChangeListener salesforceListener;
    @Autowired
    protected HubSpotWebhookListener hubspotListener;
    @Autowired
    protected OutboxDispatcher dispatcher;
    @Autowired
    protected AuditLog audit;
    @Autowired
    protected JdbcClient jdbc;
    @Autowired
    protected JsonMapper json;

    @BeforeEach
    void cleanState() {
        jdbc.sql("""
                truncate table dead_letter, ambiguous_match, audit_log, published_event, outbox, sync_state,
                    processed_message, xref, deal, organization restart identity cascade
                """).update();
        SALESFORCE.reset();
        HUBSPOT.reset();
        CLOCK.set(Instant.parse("2026-12-05T09:00:00Z"));
    }

    /** Delivers outbox messages until nothing is due now. */
    protected void drain() {
        for (int i = 0; i < 50 && dispatcher.runOnce() > 0; i++) {
            // keep going: one message per subject per pass preserves per-subject order
        }
    }

    /** A Salesforce Change Data Capture event for an Opportunity update, with a fresh commit timestamp. */
    protected String cdcEvent(String opportunityId, String commitUser) {
        return cdcEvent(opportunityId, commitUser, COMMIT_TS.addAndGet(1000));
    }

    protected String cdcEvent(String opportunityId, String commitUser, long commitTimestamp) {
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("entityName", "Opportunity");
        header.put("recordIds", List.of(opportunityId));
        header.put("changeType", "UPDATE");
        header.put("transactionKey", "tx-" + commitTimestamp);
        header.put("sequenceNumber", 1);
        header.put("commitTimestamp", commitTimestamp);
        header.put("commitUser", commitUser);
        header.put("changedFields", List.of("StageName", "IsClosed", "IsWon"));
        return json.writeValueAsString(Map.of("ChangeEventHeader", header));
    }

    /** A HubSpot webhook delivery with one company property change. */
    protected String webhook(String companyId, String property, String value, String changeSource, String sourceId,
                             long occurredAt) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("eventId", occurredAt);
        e.put("subscriptionId", 1001);
        e.put("portalId", 777);
        e.put("occurredAt", occurredAt);
        e.put("subscriptionType", "company.propertyChange");
        e.put("attemptNumber", 0);
        e.put("objectId", companyId);
        e.put("propertyName", property);
        e.put("propertyValue", value);
        e.put("changeSource", changeSource);
        e.put("sourceId", sourceId);
        return json.writeValueAsString(List.of(e));
    }

    protected List<AuditAction> actions() {
        return audit.recent(500).reversed().stream().map(AuditEntry::action).toList();
    }

    protected long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }

    /** Seeds Acme: an open Salesforce deal and a matching HubSpot company. */
    protected void seedAcme() {
        SALESFORCE.putAccount("001ACME", "Acme Corp", "https://www.acme.com/about", "Technology");
        SALESFORCE.putOpportunity("006ACME", "001ACME", "Negotiation/Review", false, false);
        HUBSPOT.putCompany("101", "Acme", "acme.com", "COMPUTER_SOFTWARE", "salesqualifiedlead");
    }

    protected void winAcmeDeal() {
        SALESFORCE.putOpportunity("006ACME", "001ACME", "Closed Won", true, true);
    }
}
