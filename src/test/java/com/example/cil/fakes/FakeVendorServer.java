package com.example.cil.fakes;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import tools.jackson.databind.json.JsonMapper;

/**
 * An in-process fake vendor API: a real HTTP server on a random port, with in-memory state and
 * failure injection. Adapters talk to it over HTTP exactly as they would to the vendor, so the
 * adapter's HTTP code and error classification are exercised, not mocked.
 */
public abstract class FakeVendorServer implements AutoCloseable {
    protected final JsonMapper json = JsonMapper.builder().build();
    private final HttpServer server;
    private final List<RecordedRequest> requests = Collections.synchronizedList(new ArrayList<>());
    private final Deque<Failure> oneShot = new ArrayDeque<>();
    private volatile Failure persistent;
    private static final ThreadLocal<Boolean> SIMULATED_UI = ThreadLocal.withInitial(() -> false);
    private final java.util.concurrent.atomic.AtomicInteger purges = new java.util.concurrent.atomic.AtomicInteger();

    public record RecordedRequest(String method, String path, String query, String body) {
    }

    /** A canned failure for requests with this HTTP method (null matches any method). */
    public record Failure(String method, int status, Map<String, String> headers, String body, Duration delay) {
    }

    protected record Response(int status, Object body, Map<String, String> headers) {
        protected Response(int status, Object body) {
            this(status, body, Map.of());
        }
    }

    protected FakeVendorServer() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", this::handle);
        server.start();
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** The next matching request fails this way, then behaviour returns to normal. */
    public synchronized void failNext(Failure failure) {
        oneShot.add(failure);
    }

    /** Every matching request fails this way until {@link #reset()} or {@link #stopFailing()}. */
    public void failAlways(Failure failure) {
        persistent = failure;
    }

    public void stopFailing() {
        persistent = null;
    }

    public synchronized void reset() {
        oneShot.clear();
        persistent = null;
        requests.clear();
        purges.set(0);
        clearState();
    }

    public List<RecordedRequest> requests(String method, String pathPrefix) {
        synchronized (requests) {
            return requests.stream()
                    .filter(r -> r.method().equals(method) && r.path().startsWith(pathPrefix))
                    .toList();
        }
    }

    /** How many times the Mockoon admin reset ({@code POST /mockoon-admin/state/purge}) was called. */
    public int purges() {
        return purges.get();
    }

    /** True while handling a request the demo marked as a person's edit in the vendor's UI. */
    protected boolean simulatedUi() {
        return SIMULATED_UI.get();
    }

    protected abstract void clearState();

    /** Mockoon's reset puts the seed data back; the fakes have no seed, so by default nothing changes. */
    protected void onPurge() {
    }

    protected abstract Response route(String method, String path, Map<String, String> query, String body);

    private void handle(HttpExchange ex) throws IOException {
        try (ex) {
            String method = ex.getRequestMethod();
            String path = ex.getRequestURI().getPath();
            String rawQuery = ex.getRequestURI().getRawQuery();
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            requests.add(new RecordedRequest(method, path, rawQuery, body));

            if (method.equals("POST") && path.equals("/mockoon-admin/state/purge")) {
                purges.incrementAndGet();
                stopFailing();
                onPurge();
                send(ex, 200, "{\"response\":\"Server has been reset to its initial state\"}");
                return;
            }
            Failure failure = takeFailure(method);
            if (failure != null) {
                if (failure.delay() != null) {
                    Thread.sleep(failure.delay().toMillis());
                }
                failure.headers().forEach((k, v) -> ex.getResponseHeaders().add(k, v));
                send(ex, failure.status(), failure.body());
                return;
            }
            SIMULATED_UI.set(ex.getRequestHeaders().containsKey("X-Simulated-UI"));
            Response r = route(method, path, parseQuery(rawQuery), body);
            r.headers().forEach((k, v) -> ex.getResponseHeaders().add(k, v));
            send(ex, r.status(), r.body() == null ? null
                    : r.body() instanceof String s ? s : json.writeValueAsString(r.body()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            // client gave up (timeout test); nothing to do
        }
    }

    private synchronized Failure takeFailure(String method) {
        for (var it = oneShot.iterator(); it.hasNext(); ) {
            Failure f = it.next();
            if (f.method() == null || f.method().equals(method)) {
                it.remove();
                return f;
            }
        }
        Failure p = persistent;
        return p != null && (p.method() == null || p.method().equals(method)) ? p : null;
    }

    private static void send(HttpExchange ex, int status, String body) throws IOException {
        if (body == null || status == 204) {
            ex.sendResponseHeaders(status, -1);
            return;
        }
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static Map<String, String> parseQuery(String raw) {
        Map<String, String> q = new LinkedHashMap<>();
        if (raw == null || raw.isEmpty()) {
            return q;
        }
        for (String pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            String k = URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), StandardCharsets.UTF_8);
            String v = eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            q.put(k, v);
        }
        return q;
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
