package com.example.cil.adapter.hubspot;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.cil.canonical.Industry;
import com.example.cil.canonical.LifecycleStage;
import com.example.cil.port.OrganizationSnapshot;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class HubSpotMapperTest {

    private static HubSpotDtos.Company company(String lifecycle, String industry) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("name", "Acme");
        p.put("domain", "www.acme.com");
        p.put("lifecyclestage", lifecycle);
        p.put("industry", industry);
        return new HubSpotDtos.Company("101", p, null);
    }

    @Test
    @DisplayName("Lossy inbound: subscriber and lead both become Prospect")
    void subscriberAndLeadAreProspect() {
        assertThat(HubSpotMapper.toCanonicalLifecycle("subscriber")).isEqualTo(LifecycleStage.Prospect);
        assertThat(HubSpotMapper.toCanonicalLifecycle("lead")).isEqualTo(LifecycleStage.Prospect);
        assertThat(HubSpotMapper.toOrganization(company("subscriber", null)).extensions().get("marketing.hubspot"))
                .containsEntry("lifecyclestage", "subscriber");
    }

    @Test
    @DisplayName("Lossy inbound: evangelist has no canonical value, becomes Customer with a flag")
    void evangelistIsCustomerWithFlag() {
        OrganizationSnapshot o = HubSpotMapper.toOrganization(company("evangelist", null));
        assertThat(o.lifecycleStage()).isEqualTo(LifecycleStage.Customer);
        assertThat(o.extensions().get("marketing.hubspot")).containsEntry("evangelist", true);
    }

    @Test
    @DisplayName("Lossy outbound: FormerCustomer and Disqualified have no HubSpot value, written as other")
    void formerCustomerIsOther() {
        assertThat(HubSpotMapper.toHubSpotLifecycle(LifecycleStage.FormerCustomer)).isEqualTo("other");
        assertThat(HubSpotMapper.toHubSpotLifecycle(LifecycleStage.Disqualified)).isEqualTo("other");
    }

    @Test
    @DisplayName("Unknown or ambiguous lifecycle value (other, custom stage) is not guessed: null, raw kept")
    void unknownLifecycleIsNotGuessed() {
        assertThat(HubSpotMapper.toCanonicalLifecycle("other")).isNull();
        assertThat(HubSpotMapper.toCanonicalLifecycle("1234567")).isNull();
        OrganizationSnapshot o = HubSpotMapper.toOrganization(company("1234567", null));
        assertThat(o.lifecycleStage()).isNull();
        assertThat(o.extensions().get("marketing.hubspot")).containsEntry("lifecyclestage", "1234567");
    }

    @Test
    void industryMapping() {
        assertThat(HubSpotMapper.toCanonicalIndustry("COMPUTER_SOFTWARE")).isEqualTo(Industry.Technology);
        assertThat(HubSpotMapper.toCanonicalIndustry("WINE_AND_SPIRITS")).isEqualTo(Industry.Unmapped);
        assertThat(HubSpotMapper.toCanonicalIndustry("")).isNull();
        assertThat(HubSpotMapper.toOrganization(company("lead", "WINE_AND_SPIRITS")).extensions()
                .get("marketing.hubspot")).containsEntry("industry", "WINE_AND_SPIRITS");
    }

    @Test
    void domainIsNormalised() {
        assertThat(HubSpotMapper.toOrganization(company("lead", null)).primaryDomain()).isEqualTo("acme.com");
    }

    @Test
    void backwardMoveDetection() {
        assertThat(HubSpotMapper.isBackwardMove("opportunity", "salesqualifiedlead")).isTrue();
        assertThat(HubSpotMapper.isBackwardMove("lead", "customer")).isFalse();
        assertThat(HubSpotMapper.isBackwardMove(null, "customer")).isFalse();
    }
}
