package com.example.cil.ops;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.cil.IntegrationTestBase;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/** The dashboard is read-only and needs the guest login; the guest cannot change anything. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "cil.dispatcher.enabled=false")
class OperatorAccessTest extends IntegrationTestBase {

    @LocalServerPort
    int port;

    private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();

    private HttpResponse<String> send(String method, String path, boolean asGuest) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .method(method, HttpRequest.BodyPublishers.noBody());
        if (asGuest) {
            b.header("Authorization", "Basic "
                    + Base64.getEncoder().encodeToString("guest:guest".getBytes(StandardCharsets.UTF_8)));
        }
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void dashboardRequiresLogin() throws Exception {
        assertThat(send("GET", "/", false).statusCode()).isIn(302, 401);
        assertThat(send("GET", "/v1/ops/summary", false).statusCode()).isIn(302, 401);
    }

    @Test
    void guestCanReadEveryPage() throws Exception {
        seedAcme();
        winAcmeDeal();
        salesforceListener.onChangeEvent(cdcEvent("006ACME", "005SALESREP"));
        drain();

        HttpResponse<String> overview = send("GET", "/", true);
        assertThat(overview.statusCode()).isEqualTo(200);
        assertThat(overview.body()).contains("Acme Corp", "Customer");
        HttpResponse<String> record = send("GET", "/ops/records?q=acme.com", true);
        assertThat(record.statusCode()).isEqualTo(200);
        assertThat(record.body()).contains("LIFECYCLE_CHANGED", "WRITE_APPLIED", "hubspot");
        assertThat(record.body()).as("direction of each decision")
                .contains("SALES → PBC", "PBC → MARKETING", "PBC ↔ MARKETING", "PBC → CONSUMERS");
        assertThat(send("GET", "/v1/ops/records/acme.com/history", true).body())
                .contains("\"direction\":\"SALES → PBC\"", "\"direction\":\"PBC → MARKETING\"");
        assertThat(send("GET", "/ops/problems", true).statusCode()).isEqualTo(200);
        // The search page itself, before any query, and a query that finds nothing.
        assertThat(send("GET", "/ops/records", true).statusCode()).isEqualTo(200);
        HttpResponse<String> miss = send("GET", "/ops/records?q=unknown.example", true);
        assertThat(miss.statusCode()).isEqualTo(200);
        assertThat(miss.body()).contains("No organization found");
        assertThat(send("GET", "/v1/ops/records/acme.com/history", true).statusCode()).isEqualTo(200);
    }

    @Test
    @DisplayName("The guest account cannot change anything")
    void guestCannotWrite() throws Exception {
        assertThat(send("POST", "/v1/ops/summary", true).statusCode()).isIn(401, 403);
        assertThat(send("DELETE", "/ops/records", true).statusCode()).isIn(401, 403);
    }

    @Test
    void canonicalApiServesCanonicalOnly() throws Exception {
        seedAcme();
        winAcmeDeal();
        salesforceListener.onChangeEvent(cdcEvent("006ACME", "005SALESREP"));

        HttpResponse<String> r = send("GET", "/v1/organizations?domain=acme.com", false);
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.body()).contains("\"lifecycleStage\":\"Customer\"", "urn:cil:org:")
                .doesNotContain("001ACME", "006ACME", "\"101\"");
        // Vendor names appear only as source namespaces inside the extension area (DESIGN.md 3.5).
        assertThat(json.readTree(r.body()).propertyNames()).containsExactlyInAnyOrder("id", "displayName",
                "primaryDomain", "industry", "lifecycleStage", "hasPurchased", "extensions", "version");
    }
}
