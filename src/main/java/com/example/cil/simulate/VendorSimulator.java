package com.example.cil.simulate;

import com.example.cil.adapter.http.VendorHttp;
import com.example.cil.adapter.hubspot.HubSpotProperties;
import com.example.cil.adapter.hubspot.HubSpotWebhookListener;
import com.example.cil.adapter.salesforce.SalesforceChangeListener;
import com.example.cil.adapter.salesforce.SalesforceProperties;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/internal/simulate")
public class VendorSimulator {
    private static final String DEMO_SALES_REP = "005DEMOREP";
    private static final String DEMO_MARKETER = "userId:9001";
    private static final String SIMULATED_UI_HEADER = "X-Simulated-UI";

    private final SalesforceProperties sfProps;
    private final RestClient salesforce;
    private final RestClient hubspot;
    private final SalesforceChangeListener salesforceListener;
    private final HubSpotWebhookListener hubspotListener;
    private final JsonMapper json;
    private final Clock clock;
    private final AtomicReference<String> lastSalesforceEvent = new AtomicReference<>();
    private final AtomicReference<String> lastHubSpotWebhook = new AtomicReference<>();

    public VendorSimulator(SalesforceProperties sfProps, HubSpotProperties hsProps,
                           SalesforceChangeListener salesforceListener, HubSpotWebhookListener hubspotListener,
                           JsonMapper json, Clock clock) {
        this.sfProps = sfProps;
        this.salesforce = VendorHttp.client(sfProps.baseUrl(), Duration.ofSeconds(5));
        this.hubspot = VendorHttp.client(hsProps.baseUrl(), Duration.ofSeconds(5));
        this.salesforceListener = salesforceListener;
        this.hubspotListener = hubspotListener;
        this.json = json;
        this.clock = clock;
    }

    /** {@code isClosed}/{@code isWon} default from the stage name, as Salesforce derives them. */
    public record OpportunityStageChange(String opportunityId, String stageName, Boolean isClosed, Boolean isWon) {
    }

    public record CompanyEdit(String companyId, String property, String value) {
    }

    /** A sales rep moves an Opportunity to a stage in Salesforce; Salesforce emits a CDC event. */
    @PostMapping("/salesforce/opportunity-stage")
    public ResponseEntity<Map<String, Object>> opportunityStage(@RequestBody OpportunityStageChange req) {
        boolean closed = req.isClosed() != null ? req.isClosed() : req.stageName().startsWith("Closed");
        boolean won = req.isWon() != null ? req.isWon() : "Closed Won".equals(req.stageName());
        long now = clock.millis();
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
        header.put("commitTimestamp", now);
        header.put("commitUser", DEMO_SALES_REP);
        header.put("changedFields", List.of("StageName", "IsClosed", "IsWon"));
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("ChangeEventHeader", header);
        event.put("StageName", req.stageName());
        event.put("IsClosed", closed);
        event.put("IsWon", won);
        String payload = json.writeValueAsString(event);
        lastSalesforceEvent.set(payload);
        return ResponseEntity.ok(Map.of("changesProcessed", salesforceListener.onChangeEvent(payload),
                "deliveredEvent", event));
    }

    /** Delivers the last Salesforce change event again, as at-least-once delivery may. */
    @PostMapping("/salesforce/redeliver-last")
    public ResponseEntity<Map<String, Object>> redeliverSalesforce() {
        String payload = lastSalesforceEvent.get();
        if (payload == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(Map.of("changesProcessed", salesforceListener.onChangeEvent(payload)));
    }

    /** A marketer edits a company property in HubSpot's UI; HubSpot posts a webhook. */
    @PostMapping("/hubspot/company-edit")
    public ResponseEntity<Map<String, Object>> companyEdit(@RequestBody CompanyEdit req) {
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
        return ResponseEntity.ok(Map.of("changesProcessed", hubspotListener.onWebhook(payload),
                "deliveredWebhook", List.of(event)));
    }

    /** Delivers the last HubSpot webhook again. */
    @PostMapping("/hubspot/redeliver-last")
    public ResponseEntity<Map<String, Object>> redeliverHubSpot() {
        String payload = lastHubSpotWebhook.get();
        if (payload == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(Map.of("changesProcessed", hubspotListener.onWebhook(payload)));
    }
}
