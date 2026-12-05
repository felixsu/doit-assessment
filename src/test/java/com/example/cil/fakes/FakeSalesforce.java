package com.example.cil.fakes;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.core.type.TypeReference;

/**
 * Fake Salesforce REST API: Accounts and Opportunities, SOQL (LIKE on Website, or every record of the
 * object in FROM), partial PATCH, and the Mockoon admin reset the demo uses.
 */
public class FakeSalesforce extends FakeVendorServer {
    private static final String PREFIX = "/services/data/v60.0";
    private static final Pattern SOBJECT = Pattern.compile(PREFIX + "/sobjects/(Account|Opportunity)/([^/]+)");
    private static final Pattern LIKE = Pattern.compile("Website LIKE '%(.+?)%'");

    private final Map<String, Map<String, Object>> accounts = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Object>> opportunities = new ConcurrentHashMap<>();

    /** Salesforce's answer when the org's API request allocation is used up (403, not 429). */
    public static Failure requestLimitExceeded() {
        return new Failure(null, 403, Map.of(),
                "[{\"message\":\"TotalRequests Limit exceeded.\",\"errorCode\":\"REQUEST_LIMIT_EXCEEDED\"}]", null);
    }

    public static Failure serverError(String method) {
        return new Failure(method, 503, Map.of(),
                "[{\"message\":\"Service Unavailable\",\"errorCode\":\"SERVER_UNAVAILABLE\"}]", null);
    }

    public static Failure slow(Duration delay) {
        return new Failure(null, 200, Map.of(), "{}", delay);
    }

    public void putAccount(String id, String name, String website, String industry) {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("attributes", Map.of("type", "Account"));
        a.put("Id", id);
        a.put("Name", name);
        a.put("Website", website);
        a.put("Industry", industry);
        a.put("SystemModstamp", "2026-12-01T10:00:00.000+0000");
        accounts.put(id, a);
    }

    public void putOpportunity(String id, String accountId, String stageName, boolean closed, boolean won) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("attributes", Map.of("type", "Opportunity"));
        o.put("Id", id);
        o.put("Name", "Deal " + id);
        o.put("AccountId", accountId);
        o.put("StageName", stageName);
        o.put("IsClosed", closed);
        o.put("IsWon", won);
        o.put("SystemModstamp", "2026-12-01T10:00:00.000+0000");
        opportunities.put(id, o);
    }

    public Map<String, Object> account(String id) {
        return accounts.get(id);
    }

    @Override
    protected void clearState() {
        accounts.clear();
        opportunities.clear();
    }

    @Override
    protected Response route(String method, String path, Map<String, String> query, String body) {
        Matcher m = SOBJECT.matcher(path);
        if (m.matches()) {
            Map<String, Map<String, Object>> table = m.group(1).equals("Account") ? accounts : opportunities;
            Map<String, Object> record = table.get(m.group(2));
            if (record == null) {
                return new Response(404, "[{\"errorCode\":\"NOT_FOUND\",\"message\":\"The requested resource does not exist\"}]");
            }
            return switch (method) {
                case "GET" -> new Response(200, record);
                case "PATCH" -> {
                    record.putAll(json.readValue(body, new TypeReference<Map<String, Object>>() {
                    }));
                    yield new Response(204, null);
                }
                default -> new Response(405, null);
            };
        }
        if (path.equals(PREFIX + "/query") && method.equals("GET")) {
            String soql = query.getOrDefault("q", "");
            Matcher like = LIKE.matcher(soql);
            List<Map<String, Object>> records = new ArrayList<>();
            if (soql.contains("FROM Opportunity")) {
                records.addAll(opportunities.values());
            } else if (soql.contains("FROM Account") && !like.find(0)) {
                records.addAll(accounts.values());
            } else if (like.find(0)) {
                String needle = like.group(1).toLowerCase();
                accounts.values().stream()
                        .filter(a -> a.get("Website") != null
                                && a.get("Website").toString().toLowerCase().contains(needle))
                        .forEach(records::add);
            }
            return new Response(200, Map.of("totalSize", records.size(), "done", true, "records", records));
        }
        return new Response(404, "[{\"errorCode\":\"NOT_FOUND\",\"message\":\"unknown path\"}]");
    }
}
