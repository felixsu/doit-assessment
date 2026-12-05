package com.example.cil.adapter.hubspot;

import com.example.cil.adapter.Translation;
import com.example.cil.adapter.http.VendorHttp;
import com.example.cil.canonical.Industry;
import com.example.cil.canonical.LifecycleStage;
import com.example.cil.port.OrganizationField;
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
import java.util.Set;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/** The marketing system adapter (HubSpot CRM v3 API and webhooks). */
@Component
public class HubSpotAdapter implements VendorAdapter {
    static final String SYSTEM = "hubspot";
    private static final String COMPANIES = "/crm/v3/objects/companies";
    private static final Map<String, OrganizationField> WATCHED = Map.of(
            HubSpotMapper.NAME, OrganizationField.displayName,
            HubSpotMapper.INDUSTRY, OrganizationField.industry,
            HubSpotMapper.LIFECYCLE, OrganizationField.lifecycleStage);
    private static final Set<String> AUTOMATED_SOURCES = Set.of("INTEGRATION", "API");

    private final HubSpotProperties props;
    private final RestClient http;
    private final JsonMapper json;

    public HubSpotAdapter(HubSpotProperties props, JsonMapper json) {
        this.props = props;
        this.http = VendorHttp.client(props.baseUrl(), props.timeout());
        this.json = json;
    }

    @Override
    public SystemRole role() {
        return SystemRole.MARKETING;
    }

    @Override
    public String systemName() {
        return SYSTEM;
    }

    @Override
    public Optional<OrganizationSnapshot> readOrganization(String nativeId) {
        return fetchCompany(nativeId).map(HubSpotMapper::toOrganization);
    }

    @Override
    public List<VendorMatch> findOrganizationsByDomain(String domain) {
        Map<String, Object> search = Map.of(
                "filterGroups", List.of(Map.of("filters",
                        List.of(Map.of("propertyName", HubSpotMapper.DOMAIN, "operator", "EQ", "value", domain)))),
                "properties", HubSpotMapper.PROPERTIES,
                "limit", 10);
        HubSpotDtos.SearchResult result = VendorHttp.call(SYSTEM, () -> http.post()
                .uri(COMPANIES + "/search").body(search).retrieve().body(HubSpotDtos.SearchResult.class));
        List<VendorMatch> matches = new ArrayList<>();
        for (HubSpotDtos.Company c : result == null || result.results() == null
                ? List.<HubSpotDtos.Company>of() : result.results()) {
            OrganizationSnapshot snapshot = HubSpotMapper.toOrganization(c);
            if (domain.equals(snapshot.primaryDomain())) {
                matches.add(new VendorMatch(c.id(), snapshot));
            }
        }
        return matches;
    }

    /**
     * Reads the company first so that it writes only what differs, never flattens a more
     * detailed HubSpot value that already means the same thing (for example {@code evangelist}
     * for Customer), and clears the lifecycle before a backward move, which HubSpot requires.
     */
    @Override
    public boolean updateOrganization(String nativeId, OrganizationPatch patch) {
        HubSpotDtos.Company current = fetchCompany(nativeId).orElseThrow(() ->
                new VendorException.Permanent("company " + nativeId + " not found", null));
        Map<String, Object> props = new LinkedHashMap<>();
        boolean clearLifecycleFirst = false;
        for (Map.Entry<OrganizationField, Object> e : patch.fields().entrySet()) {
            switch (e.getKey()) {
                case displayName -> {
                    if (!e.getValue().equals(current.prop(HubSpotMapper.NAME))) {
                        props.put(HubSpotMapper.NAME, e.getValue());
                    }
                }
                case industry -> {
                    Industry target = (Industry) e.getValue();
                    String value = HubSpotMapper.toHubSpotIndustry(target);
                    if (value != null && HubSpotMapper.toCanonicalIndustry(current.prop(HubSpotMapper.INDUSTRY)) != target) {
                        props.put(HubSpotMapper.INDUSTRY, value);
                    }
                }
                case lifecycleStage -> {
                    LifecycleStage target = (LifecycleStage) e.getValue();
                    String now = current.prop(HubSpotMapper.LIFECYCLE);
                    String value = HubSpotMapper.toHubSpotLifecycle(target);
                    boolean same = value.equals(now) || HubSpotMapper.toCanonicalLifecycle(now) == target;
                    if (!same) {
                        props.put(HubSpotMapper.LIFECYCLE, value);
                        clearLifecycleFirst = HubSpotMapper.isBackwardMove(now, value);
                    }
                }
            }
        }
        if (props.isEmpty()) {
            return false;
        }
        if (clearLifecycleFirst) {
            patchCompany(nativeId, Map.of(HubSpotMapper.LIFECYCLE, ""));
        }
        patchCompany(nativeId, props);
        return true;
    }

    /**
     * Translates a webhook delivery (a JSON array of events) into canonical field edits. Events
     * made by the PBC's own app are dropped (echo guard, assumption A8).
     */
    public Translation translate(String webhookJson) {
        HubSpotDtos.WebhookEvent[] events = json.readValue(webhookJson, HubSpotDtos.WebhookEvent[].class);
        List<VendorChange> changes = new ArrayList<>();
        List<VendorRef> echoes = new ArrayList<>();
        for (HubSpotDtos.WebhookEvent ev : events) {
            OrganizationField field = WATCHED.get(ev.propertyName());
            if (!"company.propertyChange".equals(ev.subscriptionType()) || field == null) {
                continue;
            }
            if (AUTOMATED_SOURCES.contains(ev.changeSource()) && props.appId() != null
                    && props.appId().equals(ev.sourceId())) {
                echoes.add(new VendorRef(SystemRole.MARKETING, ev.objectId()));
                continue;
            }
            Object value = switch (field) {
                case displayName -> ev.propertyValue();
                case industry -> HubSpotMapper.toCanonicalIndustry(ev.propertyValue());
                case lifecycleStage -> HubSpotMapper.toCanonicalLifecycle(ev.propertyValue());
            };
            changes.add(new VendorChange.OrganizationFieldEdited(
                    new VendorRef(SystemRole.MARKETING, ev.objectId()),
                    ev.occurredAt() + ":" + ev.propertyName(),
                    ev.changeSource() + (ev.sourceId() == null ? "" : " " + ev.sourceId()),
                    field, value, ev.propertyValue()));
        }
        return new Translation(changes, echoes, echoes.isEmpty() ? null : "written by the PBC's own HubSpot app");
    }

    private void patchCompany(String id, Map<String, Object> properties) {
        VendorHttp.run(SYSTEM, () -> http.patch()
                .uri(COMPANIES + "/{id}", id)
                .body(Map.of("properties", properties))
                .retrieve()
                .toBodilessEntity());
    }

    private Optional<HubSpotDtos.Company> fetchCompany(String id) {
        try {
            return Optional.ofNullable(VendorHttp.call(SYSTEM, () -> http.get()
                    .uri(b -> b.path(COMPANIES + "/{id}")
                            .queryParam("properties", String.join(",", HubSpotMapper.PROPERTIES)).build(id))
                    .retrieve()
                    .body(HubSpotDtos.Company.class)));
        } catch (VendorException.Permanent e) {
            if (e.getCause() instanceof HttpClientErrorException.NotFound) {
                return Optional.empty();
            }
            throw e;
        }
    }
}
