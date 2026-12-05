package com.example.cil.simulate;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.cil.IntegrationTestBase;
import com.example.cil.ops.OpsService;
import com.example.cil.store.AuditAction;
import com.example.cil.store.AuditEntry;
import com.example.cil.store.DeadLetter;
import java.net.CookieManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/** The Debugger page drives the demo through real form posts, as a browser would, CSRF token included. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "cil.dispatcher.enabled=false")
class DebuggerTest extends IntegrationTestBase {
    private static final Pattern CSRF = Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"");

    @LocalServerPort
    int port;
    @Autowired
    OpsService ops;

    private HttpClient http;

    @BeforeEach
    void browser() {
        http = HttpClient.newBuilder().cookieHandler(new CookieManager())
                .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Authorization",
                "Basic " + Base64.getEncoder().encodeToString("guest:guest".getBytes(StandardCharsets.UTF_8)));
    }

    private HttpResponse<String> get(String path) throws Exception {
        return http.send(request(path).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    /** Opens the Debugger, takes the form's CSRF token, submits the form, and returns the page it lands on. */
    private String submit(String path, Map<String, String> form) throws Exception {
        Matcher token = CSRF.matcher(get("/debug").body());
        assertThat(token.find()).as("CSRF token on the page").isTrue();
        Map<String, String> fields = new LinkedHashMap<>(form);
        fields.put("_csrf", token.group(1));
        HttpResponse<String> posted = post(path, fields);
        assertThat(posted.statusCode()).as("form post redirects back").isEqualTo(302);
        assertThat(posted.headers().firstValue("Location")).hasValueSatisfying(l -> assertThat(l).endsWith("/debug"));
        return get("/debug").body();
    }

    private HttpResponse<String> post(String path, Map<String, String> fields) throws Exception {
        String body = fields.entrySet().stream()
                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "="
                        + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        return http.send(request(path).header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void pageListsTheFakeVendorsRecords() throws Exception {
        seedAcme();
        HttpResponse<String> page = get("/debug");
        assertThat(page.statusCode()).isEqualTo(200);
        assertThat(page.body()).contains("Test tooling, not part of the PBC", "Acme Corp · Negotiation/Review (006ACME)",
                "Acme · acme.com · salesqualifiedlead (101)", "Debugger");
        assertThat(get("/").body()).as("nav link on the operator pages").contains("/debug");
    }

    @Test
    void salesforceTriggerRunsClosedWonEndToEnd() throws Exception {
        seedAcme();
        String page = submit("/debug/salesforce", Map.of("opportunityId", "006ACME", "stageName", "Closed Won",
                "closedWon", "auto"));
        drain();

        assertThat(page).contains("Salesforce: 006ACME moved to", "SALES → PBC   DEAL_UPDATED", "PBC   LIFECYCLE_CHANGED", "/ops/records?q=acme.com");
        assertThat(HUBSPOT.company("101")).containsEntry("lifecyclestage", "customer");

        page = submit("/debug/salesforce/redeliver", Map.of());
        assertThat(page).contains("SALES → PBC   DUPLICATE_IGNORED").doesNotContain("LIFECYCLE_CHANGED");
    }

    @Test
    void customStageMapsToUnmapped() throws Exception {
        seedAcme();
        submit("/debug/salesforce", Map.of("opportunityId", "006ACME", "stageName", "__custom",
                "customStage", "Verbal Commit", "closedWon", "open"));
        assertThat(actions()).contains(AuditAction.MAPPING_GAP);
    }

    @Test
    void hubspotTriggerOnLifecycleIsAConflict() throws Exception {
        seedAcme();
        HUBSPOT.putCompany("101", "Acme", "acme.com", "COMPUTER_SOFTWARE", "customer");
        winAcmeDeal();
        salesforceListener.onChangeEvent(cdcEvent("006ACME", "005SALESREP"));
        drain();

        String page = submit("/debug/hubspot", Map.of("companyId", "101", "property", "lifecyclestage", "value", "lead"));
        drain();

        assertThat(page).contains("MARKETING → PBC   LIFECYCLE_CONFLICT");
        assertThat(actions()).contains(AuditAction.LIFECYCLE_CONFLICT);
        assertThat(HUBSPOT.company("101")).containsEntry("lifecyclestage", "customer");
    }

    @Test
    void resetEmptiesThePbcAndRestoresBothFakes() throws Exception {
        seedAcme();
        winAcmeDeal();
        salesforceListener.onChangeEvent(cdcEvent("006ACME", "005SALESREP"));
        drain();
        assertThat(count("select count(*) from audit_log")).isPositive();

        String page = submit("/debug/reset", Map.of());

        assertThat(page).contains("Everything reset to the seeded demo");
        for (String table : new String[] {"organization", "deal", "xref", "audit_log", "outbox", "published_event",
                "processed_message", "sync_state", "dead_letter", "ambiguous_match"}) {
            assertThat(count("select count(*) from " + table)).as(table).isZero();
        }
        assertThat(SALESFORCE.purges()).isEqualTo(1);
        assertThat(HUBSPOT.purges()).isEqualTo(1);
    }

    @Test
    void outageDeadLettersAndReplayFromTheDebugger() throws Exception {
        seedAcme();
        String page = submit("/debug/outage", Map.of("on", "true"));
        assertThat(page).contains("on: every write answers 502", "End the outage");

        submit("/debug/salesforce", Map.of("opportunityId", "006ACME", "stageName", "Closed Won", "closedWon", "auto"));
        for (int i = 0; i < 10; i++) {
            drain();
            CLOCK.advance(Duration.ofMinutes(15));
        }
        assertThat(audit.byAction(AuditAction.WRITE_RETRY_SCHEDULED, 20)).hasSize(7);
        DeadLetter dl = ops.deadLetters().getFirst();
        assertThat(get("/debug").body()).contains("/debug/dead-letters/" + dl.id() + "/replay");

        submit("/debug/outage", Map.of("on", "false"));
        page = submit("/debug/dead-letters/" + dl.id() + "/replay", Map.of());
        drain();

        assertThat(page).contains("queued for delivery again");
        assertThat(HUBSPOT.company("101")).containsEntry("lifecyclestage", "customer");
        assertThat(ops.summary().openDeadLetters()).isZero();
    }

    @Test
    void rateLimitSwitchMakesPbcWritesRetryUntilLifted() throws Exception {
        seedAcme();
        String page = submit("/debug/rate-limit", Map.of("on", "true"));
        assertThat(page).contains("HubSpot rate limit on", "on: PBC writes answer 429", "Lift the rate limit");

        submit("/debug/salesforce", Map.of("opportunityId", "006ACME", "stageName", "Closed Won", "closedWon", "auto"));
        drain();
        drain();
        AuditEntry retry = audit.byAction(AuditAction.WRITE_RETRY_SCHEDULED, 5).getFirst();
        assertThat(retry.direction()).isEqualTo("PBC → MARKETING");
        assertThat(retry.detail().get("error").toString()).contains("429");
        assertThat(retry.detail()).containsEntry("retryAfterHint", "PT2S");
        assertThat(HUBSPOT.company("101")).containsEntry("lifecyclestage", "salesqualifiedlead");

        // People editing in HubSpot are not rate limited, only the PBC's API client.
        page = submit("/debug/hubspot", Map.of("companyId", "101", "property", "name", "value", "Acme Inc"));
        assertThat(page).contains("name set to &quot;Acme Inc&quot;</strong>", "MARKETING → PBC   FIELD_CHANGE_REJECTED")
                .doesNotContain("<div class=\"result failed\">");

        submit("/debug/rate-limit", Map.of("on", "false"));
        CLOCK.advance(Duration.ofSeconds(5));
        drain();
        assertThat(HUBSPOT.company("101")).containsEntry("lifecyclestage", "customer");
        assertThat(actions()).containsSubsequence(AuditAction.WRITE_RETRY_SCHEDULED, AuditAction.WRITE_APPLIED);
    }

    @Test
    void resetSwitchesTheFaultsOff() throws Exception {
        submit("/debug/rate-limit", Map.of("on", "true"));
        submit("/debug/outage", Map.of("on", "true"));
        String page = submit("/debug/reset", Map.of());
        assertThat(page).contains("Rate-limit the PBC", "Start an outage").doesNotContain("on: PBC writes answer 429");
    }

    @Test
    void formPostWithoutCsrfTokenIsRejected() throws Exception {
        seedAcme();
        assertThat(post("/debug/reset", Map.of()).statusCode()).isEqualTo(403);
        assertThat(SALESFORCE.purges()).isZero();
    }

    @Test
    void curlResetEndpointReportsEachStep() throws Exception {
        HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/internal/demo/reset"))
                .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.body()).contains("\"ok\":true", "PBC database", "Fake HubSpot");
    }
}
