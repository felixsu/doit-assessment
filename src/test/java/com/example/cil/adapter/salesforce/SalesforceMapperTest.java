package com.example.cil.adapter.salesforce;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.cil.canonical.DealOutcome;
import com.example.cil.canonical.DealStage;
import com.example.cil.canonical.Industry;
import com.example.cil.port.DealSnapshot;
import com.example.cil.port.OrganizationSnapshot;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SalesforceMapperTest {
    private final SalesforceMapper mapper = new SalesforceMapper(Map.of(
            "Negotiation/Review", DealStage.Negotiation,
            "Closed Won", DealStage.ClosedWon,
            "Closed Lost", DealStage.ClosedLost));

    private static SalesforceDtos.Opportunity opp(String stage, boolean closed, boolean won) {
        return new SalesforceDtos.Opportunity("006X", "Deal", "001X", stage, closed, won, null);
    }

    @Test
    void mapsKnownStageAndOutcome() {
        DealSnapshot d = mapper.toDeal(opp("Closed Won", true, true));
        assertThat(d.stage()).isEqualTo(DealStage.ClosedWon);
        assertThat(d.outcome()).isEqualTo(DealOutcome.Won);
        assertThat(d.extensions()).isEmpty();
    }

    @Test
    @DisplayName("Unknown vendor stage: Unmapped, raw value kept in extensions, outcome from the flags")
    void unknownStageIsUnmappedNotGuessed() {
        DealSnapshot d = mapper.toDeal(opp("Signed - Awaiting PO", true, true));
        assertThat(d.stage()).isEqualTo(DealStage.Unmapped);
        assertThat(d.outcome()).isEqualTo(DealOutcome.Won);
        assertThat(d.extensions()).containsEntry("crm.salesforce", Map.of("stageName", "Signed - Awaiting PO"));
    }

    @Test
    @DisplayName("Outcome trusts IsClosed/IsWon over the stage name when they disagree (assumption A7)")
    void outcomeComesFromFlags() {
        assertThat(mapper.toDeal(opp("Negotiation/Review", false, false)).outcome()).isEqualTo(DealOutcome.Open);
        assertThat(mapper.toDeal(opp("Closed Lost", true, false)).outcome()).isEqualTo(DealOutcome.Lost);
    }

    @Test
    @DisplayName("Lossy: Banking and Insurance both become FinancialServices; the vendor value is kept")
    void lossyIndustryKeepsVendorDetail() {
        OrganizationSnapshot banking = mapper.toOrganization(
                new SalesforceDtos.Account("001", "Bank", "bank.com", "Banking", null));
        OrganizationSnapshot insurer = mapper.toOrganization(
                new SalesforceDtos.Account("002", "Insurer", "insurer.com", "Insurance", null));
        assertThat(banking.industry()).isEqualTo(Industry.FinancialServices);
        assertThat(insurer.industry()).isEqualTo(Industry.FinancialServices);
        assertThat(banking.extensions().get("crm.salesforce")).containsEntry("industry", "Banking");
    }

    @Test
    void unknownIndustryIsUnmapped() {
        OrganizationSnapshot o = mapper.toOrganization(
                new SalesforceDtos.Account("001", "Farm", "farm.com", "Agriculture", null));
        assertThat(o.industry()).isEqualTo(Industry.Unmapped);
        assertThat(o.extensions().get("crm.salesforce")).containsEntry("industry", "Agriculture");
    }

    @Test
    @DisplayName("Lossy: a free Website URL is normalised to a domain, the original kept")
    void websiteNormalisedToDomain() {
        OrganizationSnapshot o = mapper.toOrganization(
                new SalesforceDtos.Account("001", "Acme", "https://WWW.Acme.com/about?x=1", null, null));
        assertThat(o.primaryDomain()).isEqualTo("acme.com");
        assertThat(o.extensions().get("crm.salesforce")).containsEntry("website", "https://WWW.Acme.com/about?x=1");
        assertThat(o.lifecycleStage()).isNull(); // no standard Salesforce lifecycle field
    }

    @Test
    void outboundIndustryPicksOneRepresentative() {
        assertThat(SalesforceMapper.toSalesforceIndustry(Industry.FinancialServices)).isEqualTo("Finance");
        assertThat(SalesforceMapper.toSalesforceIndustry(Industry.Unmapped)).isNull();
    }
}
