package com.example.cil.simulate;

import com.example.cil.adapter.http.VendorHttp;
import com.example.cil.adapter.hubspot.HubSpotProperties;
import com.example.cil.adapter.hubspot.HubSpotWebhookListener;
import com.example.cil.adapter.salesforce.SalesforceChangeListener;
import com.example.cil.adapter.salesforce.SalesforceProperties;
import com.example.cil.canonical.MatchingKeys;
import com.example.cil.ops.OpsService;
import com.example.cil.port.VendorException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatusCode;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Demo and test tooling, not part of the PBC: plays the people who edit records in Salesforce and
 * HubSpot, plays the vendors' change notifications, injects HubSpot faults (outage, rate limit), and resets everything to
 * the seeded state. Backs both the curl triggers ({@link VendorSimulator}) and the Debugger page
 * ({@link DebuggerController}). Off with {@code cil.demo.enabled=false}.
 */
@Service
@ConditionalOnProperty(name = "cil.demo.enabled", havingValue = "true", matchIfMissing = true)
public class DemoService {
    private static final String DEMO_SALES_REP = "005DEMOREP";
    private static final String DEMO_MARKETER = "userId:9001";
    private static final String SIMULATED_UI_HEADER = "X-Simulated-UI";
    /** Every PBC table. Kept in step with the Flyway migrations. */
    private static final String TRUNCATE_ALL = """
            truncate table dead_letter, ambiguous_match, audit_log, published_event, outbox, sync_state,
                processed_message, xref, deal, organization restart identity cascade""";

    private final SalesforceProperties sfProps;
    private final RestClient salesforce;
    private final RestClient hubspot;
    private final String adminAuthorization;
    private final SalesforceChangeListener salesforceListener;
    private final HubSpotWebhookListener hubspotListener;
    private final OpsService ops;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final JsonMapper json;
    private final Clock clock;
    private final AtomicReference<String> lastSalesforceEvent = new AtomicReference<>();
    private final AtomicReference<String> lastHubSpotWebhook = new AtomicReference<>();

    public DemoService(SalesforceProperties sfProps, HubSpotProperties hsProps,
                       SalesforceChangeListener salesforceListener, HubSpotWebhookListener hubspotListener,
                       OpsService ops, JdbcClient jdbc, TransactionTemplate tx, JsonMapper json, Clock clock,
                       @Value("${cil.demo.mockoon-admin-token}") String mockoonAdminToken) {
        this.sfProps = sfProps;
        this.salesforce = VendorHttp.client(sfProps.baseUrl(), Duration.ofSeconds(5));
        this.hubspot = VendorHttp.client(hsProps.baseUrl(), Duration.ofSeconds(5));
        this.adminAuthorization = "Bearer " + mockoonAdminToken;
        this.salesforceListener = salesforceListener;
        this.hubspotListener = hubspotListener;
        this.ops = ops;
        this.jdbc = jdbc;
        this.tx = tx;
        this.json = json;
        this.clock = clock;
    }

    /** {@code isClosed}/{@code isWon} default from the stage name, as Salesforce derives them. */
    public record OpportunityStageChange(String opportunityId, String stageName, Boolean isClosed, Boolean isWon) {
    }

    public record CompanyEdit(String companyId, String property, String value) {
    }

    /** What the PBC did with one delivered notification. */
    public record Delivery(int changesProcessed, Object delivered) {
    }

    /** {@code domain} is the account's normalised website, for linking to the record history. */
    public record OpportunityOption(String id, String accountName, String domain, String stageName) {
    }

    public record CompanyOption(String id, String name, String domain, String lifecycleStage, String industry) {
    }

    public record ResetStep(String name, boolean ok, String detail) {
    }

    // ---- Salesforce ----------------------------------------------------------------------------

    /** A sales rep moves an Opportunity to a stage in Salesforce; Salesforce emits a CDC event. */
    public Delivery opportunityStage(OpportunityStageChange req) {
        boolean closed = req.isClosed() != null ? req.isClosed() : req.stageName().startsWith("Closed");
        boolean won = req.isWon() != null ? req.isWon() : "Closed Won".equals(req.stageName());
        VendorHttp.run("salesforce(simulated UI)", () -> salesforce.patch()
                .uri("/services/data/{v}/sobjects/Opportunity/{id}", sfProps.apiVersion(), req.opportunityId())
                .body(Map.of("StageName", req.stageName(), "IsClosed", closed, "IsWon", won,
                        "SystemModstamp", clock.instant().toString()))
                .retrieve().toBodilessEntity());

        Map<String, Object> header = new LinkedHashMap<>();
        header.put("entityName", "Opportunity");
        header.put("recordIds", List.of(req.opportunityId()));
        header.put("changeType", "UPDATE");
        header.put("changeOrigin", "com/salesforce/api/rest/60.0");
        header.put("transactionKey", UUID.randomUUID().toString());
        header.put("sequenceNumber", 1);
        header.put("commitTimestamp", clock.millis());
        header.put("commitUser", DEMO_SALES_REP);
        header.put("changedFields", List.of("StageName", "IsClosed", "IsWon"));
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("ChangeEventHeader", header);
        event.put("StageName", req.stageName());
        event.put("IsClosed", closed);
        event.put("IsWon", won);
        String payload = json.writeValueAsString(event);
        lastSalesforceEvent.set(payload);
        return new Delivery(salesforceListener.onChangeEvent(payload), event);
    }

    /** Delivers the last Salesforce change event again, as at-least-once delivery may. */
    public Optional<Delivery> redeliverSalesforce() {
        return Optional.ofNullable(lastSalesforceEvent.get())
                .map(p -> new Delivery(salesforceListener.onChangeEvent(p), json.readTree(p)));
    }

    /** Opportunities in the fake Salesforce, with their account's name, for the Debugger's picker. */
    public List<OpportunityOption> listOpportunities() {
        Map<String, JsonNode> accounts = new HashMap<>();
        soql("SELECT Id, Name, Website FROM Account").forEach(a -> accounts.put(a.path("Id").asString(), a));
        return soql("SELECT Id, AccountId, StageName FROM Opportunity").stream()
                .map(o -> {
                    JsonNode account = accounts.get(o.path("AccountId").asString());
                    return new OpportunityOption(o.path("Id").asString(),
                            account == null ? o.path("AccountId").asString() : account.path("Name").asString(),
                            account == null ? null : MatchingKeys.domain(account.path("Website").asString()),
                            o.path("StageName").asString());
                })
                .sorted(Comparator.comparing(OpportunityOption::accountName))
                .toList();
    }

    private List<JsonNode> soql(String query) {
        JsonNode body = VendorHttp.call("salesforce", () -> salesforce.get()
                .uri(b -> b.path("/services/data/{v}/query").queryParam("q", query).build(sfProps.apiVersion()))
                .retrieve().body(JsonNode.class));
        List<JsonNode> records = new ArrayList<>();
        body.path("records").forEach(records::add);
        return records;
    }

    // ---- HubSpot -------------------------------------------------------------------------------

    /** A marketer edits a company property in HubSpot's UI; HubSpot posts a webhook. */
    public Delivery companyEdit(CompanyEdit req) {
        VendorHttp.run("hubspot(simulated UI)", () -> hubspot.patch()
                .uri("/crm/v3/objects/companies/{id}", req.companyId())
                .header(SIMULATED_UI_HEADER, "true") // the fake's demo 429 is reserved for the PBC's own write
                .body(Map.of("properties", Map.of(req.property(), req.value())))
                .retrieve().toBodilessEntity());
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("eventId", ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        event.put("subscriptionId", 1001);
        event.put("portalId", 777);
        event.put("occurredAt", clock.millis());
        event.put("subscriptionType", "company.propertyChange");
        event.put("attemptNumber", 0);
        event.put("objectId", req.companyId());
        event.put("propertyName", req.property());
        event.put("propertyValue", req.value());
        event.put("changeSource", "CRM_UI");
        event.put("sourceId", DEMO_MARKETER);
        String payload = json.writeValueAsString(List.of(event));
        lastHubSpotWebhook.set(payload);
        return new Delivery(hubspotListener.onWebhook(payload), List.of(event));
    }

    /** Delivers the last HubSpot webhook again. */
    public Optional<Delivery> redeliverHubSpot() {
        return Optional.ofNullable(lastHubSpotWebhook.get())
                .map(p -> new Delivery(hubspotListener.onWebhook(p), json.readTree(p)));
    }

    /** Companies in the fake HubSpot, for the Debugger's picker. */
    public List<CompanyOption> listCompanies() {
        JsonNode body = VendorHttp.call("hubspot", () -> hubspot.get()
                .uri("/crm/v3/objects/companies").retrieve().body(JsonNode.class));
        List<CompanyOption> companies = new ArrayList<>();
        body.path("results").forEach(c -> {
            JsonNode p = c.path("properties");
            companies.add(new CompanyOption(c.path("id").asString(), p.path("name").asString(),
                    p.path("domain").asString(), p.path("lifecyclestage").asString(), p.path("industry").asString()));
        });
        companies.sort(Comparator.comparing(CompanyOption::id));
        return companies;
    }

    /** Faults the fake HubSpot can be switched into. Each is a Mockoon global variable its routes check. */
    public enum HubSpotFault {
        /** Every write answers 502 Bad Gateway, the simulated UI's included: HubSpot is down. */
        OUTAGE("hubspotOutage"),
        /** Every PBC write answers 429 with Retry-After: 2. People editing in HubSpot are not limited. */
        RATE_LIMIT("hubspotRateLimit");

        private final String variable;

        HubSpotFault(String variable) {
            this.variable = variable;
        }
    }

    public void setHubSpotFault(HubSpotFault fault, boolean on) {
        VendorHttp.run("hubspot admin", () -> hubspot.post().uri("/mockoon-admin/global-vars")
                .header("Authorization", adminAuthorization)
                .body(Map.of("key", fault.variable, "value", on ? "on" : "off"))
                .retrieve().toBodilessEntity());
    }

    /** Whether the fault is on; empty when the fake cannot be asked. */
    public Optional<Boolean> hubSpotFault(HubSpotFault fault) {
        try {
            JsonNode body = hubspot.get().uri("/mockoon-admin/global-vars/{key}", fault.variable)
                    .header("Authorization", adminAuthorization)
                    .retrieve()
                    .onStatus(HttpStatusCode::is4xxClientError, (request, response) -> {
                    }) // not set yet: off
                    .body(JsonNode.class);
            return Optional.of(body != null && "on".equals(body.path("value").asString()));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    // ---- Operations ----------------------------------------------------------------------------

    public boolean replayDeadLetter(long id) {
        return ops.replay(id);
    }

    /**
     * Back to the seeded demo: empties every PBC table, restores both fake vendors' data (which also
     * switches every HubSpot fault off and re-arms HubSpot's one-time 429), and forgets the last deliveries.
     * Each step runs even if an earlier one failed, and reports how it went.
     */
    public List<ResetStep> resetAll() {
        List<ResetStep> steps = new ArrayList<>();
        try {
            tx.executeWithoutResult(s -> jdbc.sql(TRUNCATE_ALL).update());
            steps.add(new ResetStep("PBC database", true, "every table emptied"));
        } catch (RuntimeException e) {
            steps.add(new ResetStep("PBC database", false, e.getMessage()));
        }
        steps.add(purge("Fake Salesforce", salesforce));
        steps.add(purge("Fake HubSpot", hubspot));
        lastSalesforceEvent.set(null);
        lastHubSpotWebhook.set(null);
        steps.add(new ResetStep("Simulator", true, "last Salesforce event and HubSpot webhook forgotten"));
        return steps;
    }

    private ResetStep purge(String name, RestClient vendor) {
        try {
            VendorHttp.run(name, () -> vendor.post().uri("/mockoon-admin/state/purge")
                    .header("Authorization", adminAuthorization)
                    .retrieve().toBodilessEntity());
            return new ResetStep(name, true, "seed data restored, counters and switches cleared");
        } catch (VendorException e) {
            return new ResetStep(name, false, e.getMessage());
        }
    }
}
