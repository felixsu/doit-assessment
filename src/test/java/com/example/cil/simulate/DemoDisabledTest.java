package com.example.cil.simulate;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.cil.IntegrationTestBase;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/** With the demo flag off, nothing can change state from outside: no Debugger, no triggers, no reset. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"cil.dispatcher.enabled=false", "cil.demo.enabled=false"})
class DemoDisabledTest extends IntegrationTestBase {

    @LocalServerPort
    int port;

    private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();

    private HttpResponse<String> send(String method, String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Authorization", "Basic "
                        + Base64.getEncoder().encodeToString("guest:guest".getBytes(StandardCharsets.UTF_8)))
                .method(method, HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void debuggerAndTriggersAreGone() throws Exception {
        assertThat(send("GET", "/").body()).doesNotContain("/debug");
        assertThat(send("GET", "/debug").statusCode()).isIn(403, 404);
        assertThat(send("POST", "/internal/demo/reset").statusCode()).isEqualTo(404);
        assertThat(send("POST", "/internal/simulate/salesforce/redeliver-last").statusCode()).isEqualTo(404);
    }
}
