package com.example.cil.adapter.salesforce;

import com.example.cil.canonical.DealStage;
import java.time.Duration;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param integrationUser the user id the PBC writes as; change events committed by it are our own echoes
 * @param stageMap        this company's Opportunity stage names onto canonical DealStage (per org)
 */
@ConfigurationProperties(prefix = "cil.salesforce")
public record SalesforceProperties(String baseUrl, String apiVersion, String integrationUser, Duration timeout,
                                   Map<String, DealStage> stageMap) {

    public SalesforceProperties {
        apiVersion = apiVersion == null ? "v60.0" : apiVersion;
        timeout = timeout == null ? Duration.ofSeconds(5) : timeout;
        stageMap = stageMap == null ? Map.of() : Map.copyOf(stageMap);
    }
}
