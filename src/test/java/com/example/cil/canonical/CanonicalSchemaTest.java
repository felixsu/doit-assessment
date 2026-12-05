package com.example.cil.canonical;

import static org.assertj.core.api.Assertions.assertThat;

import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SchemaValidatorsConfig;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Keeps the machine-readable schema ({@code schema/canonical/v1}) and the Java types in step:
 * canonical records serialise to documents that validate, and every enum lists the same values.
 */
class CanonicalSchemaTest {
    private static final Path SCHEMA = Path.of("schema/canonical/v1/canonical.schema.json");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static String schemaText;
    private static JsonNode defs;

    @BeforeAll
    static void load() throws Exception {
        schemaText = Files.readString(SCHEMA);
        defs = JSON.readTree(schemaText).path("$defs");
    }

    private static Set<ValidationMessage> validate(String def, Object value) throws Exception {
        String wrapper = schemaText.replaceFirst("\"\\$defs\"", "\"\\$ref\": \"#/\\$defs/" + def + "\", \"\\$defs\"");
        JsonSchema schema = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012)
                .getSchema(wrapper, SchemaValidatorsConfig.builder().formatAssertionsEnabled(true).build());
        com.fasterxml.jackson.databind.JsonNode doc =
                new com.fasterxml.jackson.databind.ObjectMapper().readTree(JSON.writeValueAsString(value));
        return schema.validate(doc);
    }

    @Test
    void organizationValidates() throws Exception {
        Organization o = new Organization(OrganizationId.newId(), "Acme", "acme.com", Industry.Technology,
                LifecycleStage.Customer, true, Map.of("crm.salesforce", Map.of("industry", "Electronics")), 3);
        assertThat(validate("Organization", o)).isEmpty();
    }

    @Test
    void personValidates() throws Exception {
        Person p = new Person(PersonId.newId(), "jane@acme.com", "Jane", "Doe", OrganizationId.newId(),
                LifecycleStage.MarketingQualified, new Consent(ConsentStatus.Granted, Instant.parse("2026-12-01T00:00:00Z")),
                Map.of(), 1);
        assertThat(validate("Person", p)).isEmpty();
    }

    @Test
    void dealValidates() throws Exception {
        Deal d = new Deal(DealId.newId(), OrganizationId.newId(), DealStage.Unmapped, DealOutcome.Won,
                Map.of("crm.salesforce", Map.of("stageName", "Signed - Awaiting PO")));
        assertThat(validate("Deal", d)).isEmpty();
    }

    @Test
    @DisplayName("A vendor-shaped document is rejected: vendor field names have no place in the model")
    void vendorFieldsRejected() throws Exception {
        Map<String, Object> vendorish = Map.of("id", OrganizationId.newId().value(), "displayName", "Acme",
                "lifecycleStage", "customer", "hasPurchased", true, "version", 1, "hs_object_id", "101");
        assertThat(validate("Organization", vendorish)).isNotEmpty();
    }

    @Test
    @DisplayName("Schema enums and Java enums list exactly the same values")
    void enumsInStep() {
        assertEnum("LifecycleStage", LifecycleStage.values());
        assertEnum("DealStage", DealStage.values());
        assertEnum("DealOutcome", DealOutcome.values());
        assertEnum("Industry", Industry.values());
        assertEnum("ConsentStatus", ConsentStatus.values());
    }

    @Test
    void schemaVersionMatches() {
        assertThat(schemaText).contains("Schema v" + SchemaVersion.CURRENT);
    }

    private static void assertEnum(String def, Enum<?>[] values) {
        List<String> inSchema = new ArrayList<>();
        defs.path(def).path("enum").forEach(n -> inSchema.add(n.asString()));
        assertThat(inSchema).as(def).containsExactlyElementsOf(Arrays.stream(values).map(Enum::name).toList());
    }
}
