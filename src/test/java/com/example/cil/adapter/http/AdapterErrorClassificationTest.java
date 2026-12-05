package com.example.cil.adapter.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.cil.adapter.hubspot.HubSpotAdapter;
import com.example.cil.adapter.hubspot.HubSpotProperties;
import com.example.cil.adapter.salesforce.SalesforceAdapter;
import com.example.cil.adapter.salesforce.SalesforceProperties;
import com.example.cil.canonical.LifecycleStage;
import com.example.cil.fakes.FakeHubSpot;
import com.example.cil.fakes.FakeSalesforce;
import com.example.cil.port.OrganizationField;
import com.example.cil.port.OrganizationPatch;
import com.example.cil.port.VendorException;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Each realistic vendor failure is classified so the dispatcher knows whether to retry. */
class AdapterErrorClassificationTest {
    static final FakeSalesforce SF = new FakeSalesforce();
    static final FakeHubSpot HS = new FakeHubSpot();
    final JsonMapper json = JsonMapper.builder().build();
    SalesforceAdapter salesforce;
    HubSpotAdapter hubspot;

    @BeforeEach
    void setUp() {
        SF.reset();
        HS.reset();
        SF.putAccount("001A", "Acme", "acme.com", "Technology");
        HS.putCompany("101", "Acme", "acme.com", null, "lead");
        salesforce = new SalesforceAdapter(new SalesforceProperties(SF.baseUrl(), "v60.0", "005PBC",
                Duration.ofMillis(300), Map.of()), json);
        hubspot = new HubSpotAdapter(new HubSpotProperties(HS.baseUrl(), "4242", Duration.ofMillis(300)), json);
    }

    @AfterAll
    static void stop() {
        SF.close();
        HS.close();
    }

    @Test
    @DisplayName("HubSpot 429 is RateLimited and carries the Retry-After hint")
    void hubspot429() {
        HS.failNext(FakeHubSpot.rateLimited(null, 3));
        assertThatThrownBy(() -> hubspot.readOrganization("101"))
                .isInstanceOfSatisfying(VendorException.RateLimited.class,
                        e -> assertThat(e.retryAfter()).isEqualTo(Duration.ofSeconds(3)));
    }

    @Test
    @DisplayName("Salesforce 403 REQUEST_LIMIT_EXCEEDED is a rate limit, not a permanent error")
    void salesforceRequestLimit() {
        SF.failNext(FakeSalesforce.requestLimitExceeded());
        assertThatThrownBy(() -> salesforce.readOrganization("001A"))
                .isInstanceOfSatisfying(VendorException.RateLimited.class,
                        e -> assertThat(e.retryAfter()).isNull());
    }

    @Test
    void serverErrorIsTransient() {
        SF.failNext(FakeSalesforce.serverError(null));
        assertThatThrownBy(() -> salesforce.readOrganization("001A")).isInstanceOf(VendorException.Transient.class);
        HS.failNext(FakeHubSpot.serverError(null));
        assertThatThrownBy(() -> hubspot.readOrganization("101")).isInstanceOf(VendorException.Transient.class);
    }

    @Test
    void timeoutIsTransient() {
        SF.failNext(FakeSalesforce.slow(Duration.ofSeconds(2)));
        assertThatThrownBy(() -> salesforce.readOrganization("001A")).isInstanceOf(VendorException.Transient.class);
    }

    @Test
    @DisplayName("A validation error is permanent: retrying will not help")
    void validationErrorIsPermanent() {
        HS.editInUi("101", "lifecyclestage", "customer");
        // A raw backward move without clearing is refused by HubSpot with 400.
        HS.failNext(new FakeHubSpot.Failure("PATCH", 400, Map.of(),
                "{\"status\":\"error\",\"category\":\"VALIDATION_ERROR\"}", null));
        assertThatThrownBy(() -> hubspot.updateOrganization("101",
                OrganizationPatch.of(OrganizationField.lifecycleStage, LifecycleStage.Opportunity)))
                .isInstanceOf(VendorException.Permanent.class);
    }

    @Test
    void notFoundIsEmptyOnRead() {
        assertThat(salesforce.readOrganization("001MISSING")).isEmpty();
        assertThat(hubspot.readOrganization("999")).isEmpty();
    }

    @Test
    @DisplayName("Skip if unchanged: no PATCH when HubSpot already holds a value with the same meaning")
    void skipsUnchangedWrite() {
        HS.editInUi("101", "lifecyclestage", "evangelist");
        boolean written = hubspot.updateOrganization("101",
                OrganizationPatch.of(OrganizationField.lifecycleStage, LifecycleStage.Customer));
        assertThat(written).isFalse();
        assertThat(HS.requests("PATCH", "/")).isEmpty();
    }
}
