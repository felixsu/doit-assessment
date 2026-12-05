package com.example.cil.simulate;

import com.example.cil.ops.OpsService;
import com.example.cil.port.VendorException;
import com.example.cil.simulate.DemoService.CompanyEdit;
import com.example.cil.simulate.DemoService.Delivery;
import com.example.cil.simulate.DemoService.HubSpotFault;
import com.example.cil.simulate.DemoService.OpportunityStageChange;
import com.example.cil.simulate.DemoService.ResetStep;
import com.example.cil.store.AuditAction;
import com.example.cil.store.AuditEntry;
import com.example.cil.store.AuditLog;
import com.example.cil.store.DeadLetter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import tools.jackson.databind.json.JsonMapper;

/**
 * The Debugger page: test tooling for driving the demo from the browser. Every action posts a form,
 * then redirects back to {@code /debug} with what happened. Not part of the PBC or its operator view;
 * off with {@code cil.demo.enabled=false}.
 */
@Controller
@ConditionalOnProperty(name = "cil.demo.enabled", havingValue = "true", matchIfMissing = true)
public class DebuggerController {
    static final List<String> SALESFORCE_STAGES = List.of("Prospecting", "Qualification", "Needs Analysis",
            "Proposal/Price Quote", "Negotiation/Review", "Closed Won", "Closed Lost");
    static final List<String> HUBSPOT_LIFECYCLE = List.of("subscriber", "lead", "marketingqualifiedlead",
            "salesqualifiedlead", "opportunity", "customer", "evangelist", "other");
    static final List<String> HUBSPOT_INDUSTRY = List.of("COMPUTER_SOFTWARE", "FINANCIAL_SERVICES", "HOSPITAL_HEALTH_CARE",
            "MACHINERY", "RETAIL", "HIGHER_EDUCATION", "GOVERNMENT_ADMINISTRATION", "MANAGEMENT_CONSULTING");

    private final DemoService demo;
    private final OpsService ops;
    private final AuditLog audit;
    private final JsonMapper json;

    public DebuggerController(DemoService demo, OpsService ops, AuditLog audit, JsonMapper json) {
        this.demo = demo;
        this.ops = ops;
        this.audit = audit;
        this.json = json;
    }

    /** The outcome shown at the top of the page after an action. */
    public record Result(boolean ok, String title, List<String> lines, String payload, String recordQuery) {
    }

    @GetMapping("/debug")
    public String page(Model model) {
        List<String> warnings = new ArrayList<>();
        model.addAttribute("page", "debug");
        model.addAttribute("opportunities", load(demo::listOpportunities, "fake Salesforce", warnings));
        model.addAttribute("companies", load(demo::listCompanies, "fake HubSpot", warnings));
        model.addAttribute("outage", demo.hubSpotFault(HubSpotFault.OUTAGE).orElse(null));
        model.addAttribute("rateLimit", demo.hubSpotFault(HubSpotFault.RATE_LIMIT).orElse(null));
        model.addAttribute("deadLetters", ops.deadLetters().stream().filter(d -> d.replayedAt() == null).toList());
        model.addAttribute("salesforceStages", SALESFORCE_STAGES);
        model.addAttribute("hubspotLifecycle", HUBSPOT_LIFECYCLE);
        model.addAttribute("hubspotIndustry", HUBSPOT_INDUSTRY);
        model.addAttribute("warnings", warnings);
        return "debug";
    }

    @PostMapping("/debug/reset")
    public String reset(RedirectAttributes flash) {
        List<ResetStep> steps = demo.resetAll();
        boolean ok = steps.stream().allMatch(ResetStep::ok);
        return done(flash, new Result(ok, ok ? "Everything reset to the seeded demo" : "Reset finished with errors",
                steps.stream().map(s -> (s.ok() ? "✓ " : "✗ ") + s.name() + ": " + s.detail()).toList(), null, null));
    }

    @PostMapping("/debug/salesforce")
    public String salesforce(@RequestParam String opportunityId, @RequestParam String stageName,
                             @RequestParam(required = false) String customStage,
                             @RequestParam(defaultValue = "auto") String closedWon, RedirectAttributes flash) {
        String stage = "__custom".equals(stageName) ? Optional.ofNullable(customStage).orElse("").trim() : stageName;
        if (stage.isEmpty()) {
            return done(flash, new Result(false, "Enter a custom stage name", List.of(), null, null));
        }
        // "auto" lets the stage name decide, as Salesforce does for standard stages.
        Boolean closed = switch (closedWon) {
            case "won", "lost" -> true;
            case "open" -> false;
            default -> null;
        };
        Boolean won = switch (closedWon) {
            case "won" -> true;
            case "lost", "open" -> false;
            default -> null;
        };
        String domain = quietly(() -> demo.listOpportunities().stream().filter(o -> o.id().equals(opportunityId))
                .map(DemoService.OpportunityOption::domain).findFirst().orElse(null));
        return deliver(flash, "Salesforce: " + opportunityId + " moved to \"" + stage + "\"", domain,
                () -> demo.opportunityStage(new OpportunityStageChange(opportunityId, stage, closed, won)));
    }

    @PostMapping("/debug/salesforce/redeliver")
    public String redeliverSalesforce(RedirectAttributes flash) {
        return redeliver(flash, "Salesforce: last change event delivered again", demo::redeliverSalesforce);
    }

    @PostMapping("/debug/hubspot")
    public String hubspot(@RequestParam String companyId, @RequestParam String property, @RequestParam String value,
                          RedirectAttributes flash) {
        String domain = quietly(() -> demo.listCompanies().stream().filter(c -> c.id().equals(companyId))
                .map(DemoService.CompanyOption::domain).findFirst().orElse(null));
        return deliver(flash, "HubSpot: company " + companyId + " " + property + " set to \"" + value + "\"",
                domain, () -> demo.companyEdit(new CompanyEdit(companyId, property, value.trim())));
    }

    @PostMapping("/debug/hubspot/redeliver")
    public String redeliverHubSpot(RedirectAttributes flash) {
        return redeliver(flash, "HubSpot: last webhook delivered again", demo::redeliverHubSpot);
    }

    @PostMapping("/debug/outage")
    public String outage(@RequestParam boolean on, RedirectAttributes flash) {
        return switchFault(flash, HubSpotFault.OUTAGE, on, on ? "HubSpot outage on" : "HubSpot outage off",
                on ? "Every write to the fake HubSpot now answers 502, the HubSpot trigger above included. The PBC "
                        + "retries with backoff and dead-letters a write after 8 attempts (about two minutes)."
                        : "Writes to the fake HubSpot succeed again. Pending retries go through on their next attempt.");
    }

    @PostMapping("/debug/rate-limit")
    public String rateLimit(@RequestParam boolean on, RedirectAttributes flash) {
        return switchFault(flash, HubSpotFault.RATE_LIMIT, on,
                on ? "HubSpot rate limit on" : "HubSpot rate limit off",
                on ? "Every PBC write to the fake HubSpot now answers 429 Too Many Requests with Retry-After: 2. "
                        + "The PBC waits at least that long between attempts and dead-letters a write after 8 attempts. "
                        + "Edits from the HubSpot trigger above are not limited."
                        : "PBC writes to the fake HubSpot succeed again. Pending retries go through on their next attempt.");
    }

    private String switchFault(RedirectAttributes flash, HubSpotFault fault, boolean on, String title, String line) {
        try {
            demo.setHubSpotFault(fault, on);
            return done(flash, new Result(true, title, List.of(line), null, null));
        } catch (VendorException e) {
            return done(flash, new Result(false, "Could not switch the fake HubSpot", List.of(e.getMessage()), null, null));
        }
    }

    @PostMapping("/debug/dead-letters/{id}/replay")
    public String replay(@PathVariable long id, RedirectAttributes flash) {
        Optional<DeadLetter> dl = ops.deadLetters().stream().filter(d -> d.id() == id).findFirst();
        boolean ok = demo.replayDeadLetter(id);
        return done(flash, new Result(ok, ok ? "Dead letter #" + id + " queued for delivery again" : "Dead letter #" + id
                + " not found or already replayed", ok ? List.of("The dispatcher picks it up within a second.") : List.of(),
                null, dl.map(DeadLetter::subjectId).orElse(null)));
    }

    private String deliver(RedirectAttributes flash, String title, String recordQuery, Supplier<Delivery> action) {
        long before = lastAuditId();
        try {
            Delivery d = action.get();
            return done(flash, new Result(true, title, decisionsSince(before),
                    json.writerWithDefaultPrettyPrinter().writeValueAsString(d.delivered()), recordQuery));
        } catch (VendorException e) {
            return done(flash, new Result(false, title + " failed", List.of(e.getMessage()), null, recordQuery));
        }
    }

    private String redeliver(RedirectAttributes flash, String title, Supplier<Optional<Delivery>> action) {
        long before = lastAuditId();
        return action.get()
                .map(d -> done(flash, new Result(true, title, decisionsSince(before), null, null)))
                .orElseGet(() -> done(flash, new Result(false, "Nothing to redeliver yet",
                        List.of("Send an event first."), null, null)));
    }

    private long lastAuditId() {
        return audit.recent(1).stream().mapToLong(AuditEntry::id).findFirst().orElse(0);
    }

    /** What the PBC decided while handling the notification, from its audit log, oldest first. */
    private List<String> decisionsSince(long auditId) {
        List<String> lines = audit.recent(50).stream()
                .filter(a -> a.id() > auditId && a.action() != AuditAction.CHANGE_RECEIVED)
                .sorted(Comparator.comparingLong(AuditEntry::id))
                .map(a -> a.direction() + "   " + a.action())
                .collect(Collectors.toCollection(ArrayList::new));
        lines.add(lines.isEmpty() ? "The PBC recorded no decision." : "Writes back to the vendors (PBC → …) run from the "
                + "outbox in the background; the record history shows them.");
        return lines;
    }

    private static <T> List<T> load(Supplier<List<T>> loader, String system, List<String> warnings) {
        try {
            return loader.get();
        } catch (RuntimeException e) {
            warnings.add("Could not list records from the " + system + ": " + e.getMessage());
            return List.of();
        }
    }

    /** For the record-history link only: without it the action still runs. */
    private static String quietly(Supplier<String> lookup) {
        try {
            return lookup.get();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String done(RedirectAttributes flash, Result result) {
        flash.addFlashAttribute("result", result);
        return "redirect:/debug";
    }
}
