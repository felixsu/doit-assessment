package com.example.cil.adapter.salesforce;

import com.example.cil.adapter.Translation;
import com.example.cil.adapter.http.VendorHttp;
import com.example.cil.canonical.Industry;
import com.example.cil.canonical.LifecycleStage;
import com.example.cil.port.OrganizationPatch;
import com.example.cil.port.OrganizationSnapshot;
import com.example.cil.port.SystemRole;
import com.example.cil.port.VendorAdapter;
import com.example.cil.port.VendorChange;
import com.example.cil.port.VendorException;
import com.example.cil.port.VendorMatch;
import com.example.cil.port.VendorRef;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * The sales system adapter (Salesforce REST API and Change Data Capture). Assumed API shapes are
 * marked [verify] in DESIGN.md; a wrong guess is fixed here, not in the core.
 */
@Component
public class SalesforceAdapter implements VendorAdapter {
    static final String SYSTEM = "salesforce";

    private final SalesforceProperties props;
    private final SalesforceMapper mapper;
    private final RestClient http;
    private final JsonMapper json;

    public SalesforceAdapter(SalesforceProperties props, JsonMapper json) {
        this.props = props;
        this.mapper = new SalesforceMapper(props.stageMap());
        this.http = VendorHttp.client(props.baseUrl(), props.timeout());
        this.json = json;
    }

    @Override
    public SystemRole role() {
        return SystemRole.SALES;
    }

    @Override
    public String systemName() {
        return SYSTEM;
    }

    @Override
    public Optional<OrganizationSnapshot> readOrganization(String nativeId) {
        return fetchAccount(nativeId).map(mapper::toOrganization);
    }

    @Override
    public List<VendorMatch> findOrganizationsByDomain(String domain) {
        String soql = "SELECT Id, Name, Website, Industry, SystemModstamp FROM Account WHERE Website LIKE '%"
                + domain.replace("'", "\\'") + "%'";
        SalesforceDtos.QueryResult<SalesforceDtos.Account> result = VendorHttp.call(SYSTEM, () -> http.get()
                .uri(b -> b.path("/services/data/{v}/query").queryParam("q", soql).build(props.apiVersion()))
                .retrieve()
                .body(new ParameterizedTypeReference<SalesforceDtos.QueryResult<SalesforceDtos.Account>>() {
                }));
        List<VendorMatch> matches = new ArrayList<>();
        for (SalesforceDtos.Account a : result == null ? List.<SalesforceDtos.Account>of() : result.records()) {
            OrganizationSnapshot snapshot = mapper.toOrganization(a);
            if (domain.equals(snapshot.primaryDomain())) { // LIKE is loose; compare normalised keys
                matches.add(new VendorMatch(a.id(), snapshot));
            }
        }
        return matches;
    }

    @Override
    public boolean updateOrganization(String nativeId, OrganizationPatch patch) {
        SalesforceDtos.Account current = fetchAccount(nativeId).orElseThrow(() ->
                new VendorException.Permanent("Account " + nativeId + " not found", null));
        Map<String, Object> body = new LinkedHashMap<>();
        patch.fields().forEach((field, value) -> {
            switch (field) {
                case displayName -> {
                    if (!value.equals(current.name())) {
                        body.put("Name", value);
                    }
                }
                case industry -> {
                    // Skip if the current picklist value already means the same canonical industry.
                    if (SalesforceMapper.toCanonicalIndustry(current.industry()) != value) {
                        String sf = SalesforceMapper.toSalesforceIndustry((Industry) value);
                        if (sf != null) {
                            body.put("Industry", sf);
                        }
                    }
                }
                case lifecycleStage -> body.put(SalesforceMapper.LIFECYCLE_FIELD,
                        SalesforceMapper.toSalesforceLifecycle((LifecycleStage) value));
            }
        });
        if (body.isEmpty()) {
            return false;
        }
        VendorHttp.run(SYSTEM, () -> http.patch()
                .uri("/services/data/{v}/sobjects/Account/{id}", props.apiVersion(), nativeId)
                .body(body)
                .retrieve()
                .toBodilessEntity());
        return true;
    }

    /**
     * Translates a Change Data Capture event into canonical changes. Fetches the Opportunity and
     * its Account, because CDC update events carry only the changed fields. Events committed by
     * the PBC's own integration user are dropped here (echo guard, assumption A8).
     */
    public Translation translate(String changeEventJson) {
        SalesforceDtos.ChangeEvent event = json.readValue(changeEventJson, SalesforceDtos.ChangeEvent.class);
        SalesforceDtos.ChangeEventHeader h = event.header();
        if (h == null || !"Opportunity".equals(h.entityName())) {
            return Translation.ignored("not an Opportunity change");
        }
        if (props.integrationUser() != null && props.integrationUser().equals(h.commitUser())) {
            return new Translation(List.of(), h.recordIds().stream().map(id -> new VendorRef(SystemRole.SALES, id)).toList(),
                    "committed by the PBC integration user " + h.commitUser());
        }
        List<VendorChange> changes = new ArrayList<>();
        for (String opportunityId : h.recordIds()) {
            SalesforceDtos.Opportunity opp = fetchOpportunity(opportunityId).orElse(null);
            if (opp == null) {
                continue; // deleted since the event; reconciliation would catch it
            }
            SalesforceDtos.Account account = fetchAccount(opp.accountId()).orElseThrow(() ->
                    new VendorException.Permanent("Account " + opp.accountId() + " not found",
                            null));
            changes.add(new VendorChange.DealChanged(
                    new VendorRef(SystemRole.SALES, opp.id()),
                    Long.toString(h.commitTimestamp()),
                    h.commitTimestamp(),
                    h.commitUser(),
                    mapper.toDeal(opp),
                    new VendorRef(SystemRole.SALES, account.id()),
                    mapper.toOrganization(account)));
        }
        return new Translation(changes, List.of(), null);
    }

    private Optional<SalesforceDtos.Account> fetchAccount(String id) {
        return fetch("/services/data/{v}/sobjects/Account/{id}", id, SalesforceDtos.Account.class);
    }

    private Optional<SalesforceDtos.Opportunity> fetchOpportunity(String id) {
        return fetch("/services/data/{v}/sobjects/Opportunity/{id}", id, SalesforceDtos.Opportunity.class);
    }

    private <T> Optional<T> fetch(String path, String id, Class<T> type) {
        try {
            return Optional.ofNullable(VendorHttp.call(SYSTEM, () -> http.get()
                    .uri(path, props.apiVersion(), id).retrieve().body(type)));
        } catch (VendorException.Permanent e) {
            if (e.getCause() instanceof HttpClientErrorException.NotFound) {
                return Optional.empty();
            }
            throw e;
        }
    }
}
