package com.example.cil.adapter.hubspot;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param appId the PBC's HubSpot app id; webhook events whose sourceId is this app are our own echoes
 */
@ConfigurationProperties(prefix = "cil.hubspot")
public record HubSpotProperties(String baseUrl, String appId, Duration timeout) {

    public HubSpotProperties {
        timeout = timeout == null ? Duration.ofSeconds(5) : timeout;
    }
}
