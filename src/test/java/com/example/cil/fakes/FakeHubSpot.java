package com.example.cil.fakes;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * Fake HubSpot CRM v3 companies API: read, search by domain, partial PATCH of properties, and
 * HubSpot's rule that a lifecycle stage cannot move backward unless it is cleared first.
 */
public class FakeHubSpot extends FakeVendorServer {
    private static final String COMPANIES = "/crm/v3/objects/companies";
    private static final Pattern COMPANY = Pattern.compile(COMPANIES + "/([^/]+)");
    private static final List<String> ORDER = List.of("subscriber", "lead", "marketingqualifiedlead",
            "salesqualifiedlead", "opportunity", "customer", "evangelist", "other");

    private final Map<String, Map<String, String>> companies = new ConcurrentHashMap<>();
    /** Mockoon global variables the demo's fault switches set: {@code hubspotOutage}, {@code hubspotRateLimit}. */
    private final Map<String, String> globals = new ConcurrentHashMap<>();

    /** HubSpot's burst limit response. HubSpot does not always send Retry-After, so it is optional. */
    public static Failure rateLimited(String method, Integer retryAfterSeconds) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("X-HubSpot-RateLimit-Max", "100");
        headers.put("X-HubSpot-RateLimit-Remaining", "0");
        if (retryAfterSeconds != null) {
            headers.put("Retry-After", retryAfterSeconds.toString());
        }
        return new Failure(method, 429, headers, "{\"status\":\"error\",\"message\":\"You have reached your secondly limit.\","
                + "\"errorType\":\"RATE_LIMIT\",\"correlationId\":\"" + UUID.randomUUID() + "\",\"policyName\":\"SECONDLY\"}", null);
    }

    public static Failure serverError(String method) {
        return new Failure(method, 502, Map.of(), "{\"status\":\"error\",\"message\":\"Bad Gateway\"}", null);
    }

    public void putCompany(String id, String name, String domain, String industry, String lifecycle) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("name", name);
        p.put("domain", domain);
        p.put("industry", industry);
        p.put("lifecyclestage", lifecycle);
        companies.put(id, p);
    }

    public Map<String, String> company(String id) {
        return companies.get(id);
    }

    /** Simulates a person editing a property in HubSpot's UI (no API call recorded). */
    public void editInUi(String id, String property, String value) {
        companies.get(id).put(property, value);
    }

    @Override
    protected void clearState() {
        companies.clear();
        globals.clear();
    }

    @Override
    protected void onPurge() {
        globals.clear();
    }

    @Override
    protected Response route(String method, String path, Map<String, String> query, String body) {
        if (path.equals("/mockoon-admin/global-vars") && method.equals("POST")) {
            JsonNode v = json.readTree(body);
            globals.put(v.path("key").asString(), v.path("value").asString());
            return new Response(200, Map.of("message", "set"));
        }
        if (path.startsWith("/mockoon-admin/global-vars/") && method.equals("GET")) {
            String key = path.substring("/mockoon-admin/global-vars/".length());
            return globals.containsKey(key) ? new Response(200, Map.of("key", key, "value", globals.get(key)))
                    : new Response(404, Map.of("message", "Global variable not found"));
        }
        if (path.equals(COMPANIES) && method.equals("GET")) {
            List<Map<String, Object>> results = new ArrayList<>();
            companies.forEach((id, props) -> results.add(view(id, props)));
            return new Response(200, Map.of("results", results));
        }
        if ("on".equals(globals.get("hubspotOutage")) && method.equals("PATCH")) {
            return new Response(502, "{\"status\":\"error\",\"message\":\"Bad Gateway\"}");
        }
        if ("on".equals(globals.get("hubspotRateLimit")) && method.equals("PATCH") && !simulatedUi()) {
            return new Response(429, "{\"status\":\"error\",\"message\":\"You have reached your secondly limit.\","
                    + "\"errorType\":\"RATE_LIMIT\",\"policyName\":\"SECONDLY\"}", Map.of("Retry-After", "2"));
        }
        if (path.equals(COMPANIES + "/search") && method.equals("POST")) {
            JsonNode filter = json.readTree(body).path("filterGroups").path(0).path("filters").path(0);
            String value = filter.path("value").asString();
            List<Map<String, Object>> results = new ArrayList<>();
            companies.forEach((id, props) -> {
                if (value.equalsIgnoreCase(props.get("domain"))) {
                    results.add(view(id, props));
                }
            });
            return new Response(200, Map.of("total", results.size(), "results", results));
        }
        Matcher m = COMPANY.matcher(path);
        if (m.matches()) {
            Map<String, String> props = companies.get(m.group(1));
            if (props == null) {
                return new Response(404, "{\"status\":\"error\",\"message\":\"Object not found.\",\"category\":\"OBJECT_NOT_FOUND\"}");
            }
            return switch (method) {
                case "GET" -> new Response(200, view(m.group(1), props));
                case "PATCH" -> patch(m.group(1), props, json.readTree(body).path("properties"));
                default -> new Response(405, null);
            };
        }
        return new Response(404, "{\"status\":\"error\",\"message\":\"unknown path\"}");
    }

    private Response patch(String id, Map<String, String> props, JsonNode changes) {
        String target = changes.path("lifecyclestage").isMissingNode() ? null : changes.path("lifecyclestage").asString();
        String current = props.get("lifecyclestage");
        // HubSpot enforces the forward-only rule on API writes; a person in the UI can move it back.
        if (!simulatedUi() && target != null && !target.isEmpty() && current != null && !current.isEmpty()
                && ORDER.indexOf(target) >= 0 && ORDER.indexOf(target) < ORDER.indexOf(current)) {
            return new Response(400, "{\"status\":\"error\",\"category\":\"VALIDATION_ERROR\",\"message\":"
                    + "\"lifecyclestage cannot be set backwards from " + current + " to " + target + "\"}");
        }
        for (String name : changes.propertyNames()) {
            props.put(name, changes.path(name).asString());
        }
        return new Response(200, view(id, props));
    }

    private static Map<String, Object> view(String id, Map<String, String> props) {
        return Map.of("id", id, "properties", new LinkedHashMap<>(props), "updatedAt", "2026-12-01T10:00:00Z");
    }
}
