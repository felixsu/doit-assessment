package com.example.cil.adapter.http;

import com.example.cil.port.VendorException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.function.Supplier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/** HTTP plumbing shared by the adapters: client construction and failure classification. */
public final class VendorHttp {

    private VendorHttp() {
    }

    public static RestClient client(String baseUrl, Duration timeout) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(timeout).build());
        factory.setReadTimeout(timeout);
        return RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }

    /** Runs a vendor call and converts HTTP failures into classified {@link VendorException}s. */
    public static <T> T call(String system, Supplier<T> call) {
        try {
            return call.get();
        } catch (RestClientResponseException e) {
            throw classify(system, e);
        } catch (ResourceAccessException e) {
            throw new VendorException.Transient(system + " unreachable or timed out: " + e.getMessage(), e);
        }
    }

    public static void run(String system, Runnable call) {
        call(system, () -> {
            call.run();
            return null;
        });
    }

    static VendorException classify(String system, RestClientResponseException e) {
        int status = e.getStatusCode().value();
        String body = abbreviate(e.getResponseBodyAsString());
        if (status == 429) {
            return new VendorException.RateLimited(system + " 429 Too Many Requests: " + body,
                    retryAfter(e.getResponseHeaders()));
        }
        // Salesforce signals an exhausted API request allocation with 403, not 429.
        if (status == 403 && body.contains("REQUEST_LIMIT_EXCEEDED")) {
            return new VendorException.RateLimited(system + " 403 REQUEST_LIMIT_EXCEEDED: " + body, null);
        }
        if (status >= 500) {
            return new VendorException.Transient(system + " " + status + ": " + body, e);
        }
        return new VendorException.Permanent(system + " " + status + ": " + body, e);
    }

    /** Parses Retry-After as delta-seconds or an HTTP date. Null when absent or unreadable. */
    static Duration retryAfter(HttpHeaders headers) {
        String value = headers == null ? null : headers.getFirst(HttpHeaders.RETRY_AFTER);
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Duration.ofSeconds(Long.parseLong(value.trim()));
        } catch (NumberFormatException notSeconds) {
            try {
                ZonedDateTime at = ZonedDateTime.parse(value.trim(), DateTimeFormatter.RFC_1123_DATE_TIME);
                Duration d = Duration.between(ZonedDateTime.now(at.getZone()), at);
                return d.isNegative() ? Duration.ZERO : d;
            } catch (RuntimeException unreadable) {
                return null;
            }
        }
    }

    private static String abbreviate(String s) {
        if (s == null) {
            return "";
        }
        String oneLine = s.replaceAll("\\s+", " ").trim();
        return oneLine.length() > 300 ? oneLine.substring(0, 300) + "..." : oneLine;
    }
}
