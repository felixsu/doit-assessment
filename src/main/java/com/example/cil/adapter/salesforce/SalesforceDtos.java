package com.example.cil.adapter.salesforce;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** Raw Salesforce payload shapes. Package-private: they never leave the adapter. */
final class SalesforceDtos {

    private SalesforceDtos() {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Account(@JsonProperty("Id") String id,
                   @JsonProperty("Name") String name,
                   @JsonProperty("Website") String website,
                   @JsonProperty("Industry") String industry,
                   @JsonProperty("SystemModstamp") String systemModstamp) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Opportunity(@JsonProperty("Id") String id,
                       @JsonProperty("Name") String name,
                       @JsonProperty("AccountId") String accountId,
                       @JsonProperty("StageName") String stageName,
                       @JsonProperty("IsClosed") boolean isClosed,
                       @JsonProperty("IsWon") boolean isWon,
                       @JsonProperty("SystemModstamp") String systemModstamp) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record QueryResult<T>(int totalSize, boolean done, List<T> records) {
    }

    /** Change Data Capture event, as delivered for an Opportunity change. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record ChangeEvent(@JsonProperty("ChangeEventHeader") ChangeEventHeader header) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ChangeEventHeader(String entityName,
                             List<String> recordIds,
                             String changeType,
                             String changeOrigin,
                             String transactionKey,
                             long sequenceNumber,
                             long commitTimestamp,
                             String commitUser,
                             List<String> changedFields) {
    }
}
