package com.example.cil.adapter.hubspot;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;
import java.util.Map;

/** Raw HubSpot payload shapes (CRM v3 objects and webhooks). Package-private. */
final class HubSpotDtos {

    private HubSpotDtos() {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Company(String id, Map<String, String> properties, String updatedAt) {

        String prop(String name) {
            return properties == null ? null : properties.get(name);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record SearchResult(int total, List<Company> results) {
    }

    /** One webhook event; HubSpot posts a JSON array of these. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record WebhookEvent(long eventId,
                        long subscriptionId,
                        long portalId,
                        long occurredAt,
                        String subscriptionType,
                        int attemptNumber,
                        String objectId,
                        String propertyName,
                        String propertyValue,
                        String changeSource,
                        String sourceId) {
    }
}
