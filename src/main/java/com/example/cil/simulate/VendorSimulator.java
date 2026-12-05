package com.example.cil.simulate;

import com.example.cil.simulate.DemoService.CompanyEdit;
import com.example.cil.simulate.DemoService.Delivery;
import com.example.cil.simulate.DemoService.HubSpotFault;
import com.example.cil.simulate.DemoService.OpportunityStageChange;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Curl-friendly triggers for the demo (the Debugger page offers the same actions). They simulate a
 * person editing a record in the vendor's UI followed by the vendor's change notification, and reset
 * the demo. Test tooling, not part of the PBC; off with {@code cil.demo.enabled=false}.
 */
@RestController
@RequestMapping("/internal")
@ConditionalOnProperty(name = "cil.demo.enabled", havingValue = "true", matchIfMissing = true)
public class VendorSimulator {
    private final DemoService demo;

    public VendorSimulator(DemoService demo) {
        this.demo = demo;
    }

    @PostMapping("/simulate/salesforce/opportunity-stage")
    public Map<String, Object> opportunityStage(@RequestBody OpportunityStageChange req) {
        Delivery d = demo.opportunityStage(req);
        return Map.of("changesProcessed", d.changesProcessed(), "deliveredEvent", d.delivered());
    }

    @PostMapping("/simulate/salesforce/redeliver-last")
    public ResponseEntity<Map<String, Object>> redeliverSalesforce() {
        return ResponseEntity.of(demo.redeliverSalesforce().map(d -> Map.of("changesProcessed", d.changesProcessed())));
    }

    @PostMapping("/simulate/hubspot/company-edit")
    public Map<String, Object> companyEdit(@RequestBody CompanyEdit req) {
        Delivery d = demo.companyEdit(req);
        return Map.of("changesProcessed", d.changesProcessed(), "deliveredWebhook", d.delivered());
    }

    @PostMapping("/simulate/hubspot/redeliver-last")
    public ResponseEntity<Map<String, Object>> redeliverHubSpot() {
        return ResponseEntity.of(demo.redeliverHubSpot().map(d -> Map.of("changesProcessed", d.changesProcessed())));
    }

    /** Back to the seeded demo state: PBC tables and both fake vendors. 500 if any step failed. */
    @PostMapping("/demo/reset")
    public ResponseEntity<Map<String, Object>> reset() {
        List<DemoService.ResetStep> steps = demo.resetAll();
        boolean ok = steps.stream().allMatch(DemoService.ResetStep::ok);
        return ResponseEntity.status(ok ? 200 : 500).body(Map.of("ok", ok, "steps", steps));
    }

    /** HubSpot down: every write answers 502. */
    @PostMapping("/demo/hubspot-outage")
    public Map<String, Object> outage(@RequestParam boolean on) {
        demo.setHubSpotFault(HubSpotFault.OUTAGE, on);
        return Map.of("hubspotOutage", on);
    }

    /** HubSpot rate-limiting the PBC: every PBC write answers 429 with Retry-After: 2. */
    @PostMapping("/demo/hubspot-rate-limit")
    public Map<String, Object> rateLimit(@RequestParam boolean on) {
        demo.setHubSpotFault(HubSpotFault.RATE_LIMIT, on);
        return Map.of("hubspotRateLimit", on);
    }
}
