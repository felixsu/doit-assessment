package com.example.cil.adapter.salesforce;

import com.example.cil.canonical.DealOutcome;
import com.example.cil.canonical.DealStage;
import com.example.cil.canonical.Industry;
import com.example.cil.canonical.LifecycleStage;
import com.example.cil.canonical.MatchingKeys;
import com.example.cil.port.DealSnapshot;
import com.example.cil.port.OrganizationSnapshot;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Salesforce to and from canonical (DESIGN.md 3.3). Vendor values that have no canonical home
 * are never dropped or guessed: they map to {@code Unmapped} and the raw value is kept under the
 * {@value #NAMESPACE} extension namespace.
 */
final class SalesforceMapper {
    static final String NAMESPACE = "crm.salesforce";

    /** Assumed standard Industry picklist values; each company can customise them [verify]. Lossy: many to one. */
    private static final Map<String, Industry> INDUSTRY_IN = Map.ofEntries(
            Map.entry("Technology", Industry.Technology),
            Map.entry("Communications", Industry.Technology),
            Map.entry("Electronics", Industry.Technology),
            Map.entry("Banking", Industry.FinancialServices),
            Map.entry("Finance", Industry.FinancialServices),
            Map.entry("Insurance", Industry.FinancialServices),
            Map.entry("Healthcare", Industry.Healthcare),
            Map.entry("Biotechnology", Industry.Healthcare),
            Map.entry("Manufacturing", Industry.Manufacturing),
            Map.entry("Machinery", Industry.Manufacturing),
            Map.entry("Retail", Industry.Retail),
            Map.entry("Apparel", Industry.Retail),
            Map.entry("Education", Industry.Education),
            Map.entry("Government", Industry.PublicSector),
            Map.entry("Consulting", Industry.ProfessionalServices));

    /** Outbound picks one representative value per canonical industry (lossy). */
    private static final Map<Industry, String> INDUSTRY_OUT = Map.of(
            Industry.Technology, "Technology",
            Industry.FinancialServices, "Finance",
            Industry.Healthcare, "Healthcare",
            Industry.Manufacturing, "Manufacturing",
            Industry.Retail, "Retail",
            Industry.Education, "Education",
            Industry.PublicSector, "Government",
            Industry.ProfessionalServices, "Consulting");

    /** Assumed PBC-managed custom field: Salesforce has no standard lifecycle field on Account [verify]. */
    static final String LIFECYCLE_FIELD = "Lifecycle_Stage__c";

    private final Map<String, DealStage> stageMap;

    SalesforceMapper(Map<String, DealStage> stageMap) {
        this.stageMap = Map.copyOf(stageMap);
    }

    DealSnapshot toDeal(SalesforceDtos.Opportunity o) {
        Map<String, Object> ext = new LinkedHashMap<>();
        DealStage stage = o.stageName() == null ? null : stageMap.get(o.stageName());
        if (stage == null) {
            stage = DealStage.Unmapped;
            ext.put("stageName", o.stageName());
        }
        // Outcome comes from the closed/won flags, which Salesforce derives from the stage
        // definition; assumed more reliable than company-defined stage names [verify A7].
        DealOutcome outcome = !o.isClosed() ? DealOutcome.Open : o.isWon() ? DealOutcome.Won : DealOutcome.Lost;
        return new DealSnapshot(stage, outcome, ext.isEmpty() ? Map.of() : Map.of(NAMESPACE, ext));
    }

    OrganizationSnapshot toOrganization(SalesforceDtos.Account a) {
        Map<String, Object> ext = new LinkedHashMap<>();
        Industry industry = null;
        if (a.industry() != null && !a.industry().isBlank()) {
            industry = INDUSTRY_IN.get(a.industry());
            if (industry == null) {
                industry = Industry.Unmapped;
            }
            if (industry == Industry.Unmapped || !a.industry().equals(INDUSTRY_OUT.get(industry))) {
                ext.put("industry", a.industry()); // keep the vendor detail a lossy mapping drops
            }
        }
        String domain = MatchingKeys.domain(a.website());
        if (a.website() != null && domain != null && !a.website().equalsIgnoreCase(domain)) {
            ext.put("website", a.website()); // lossy: a free URL normalised to a domain
        }
        return new OrganizationSnapshot(a.name(), domain, industry, null,
                ext.isEmpty() ? Map.of() : Map.of(NAMESPACE, ext));
    }

    /** Canonical industry to the Salesforce picklist value, or null if there is none to write. */
    static String toSalesforceIndustry(Industry industry) {
        return industry == null ? null : INDUSTRY_OUT.get(industry);
    }

    static Industry toCanonicalIndustry(String salesforceIndustry) {
        return salesforceIndustry == null ? null : INDUSTRY_IN.getOrDefault(salesforceIndustry, Industry.Unmapped);
    }

    static String toSalesforceLifecycle(LifecycleStage stage) {
        return stage.name();
    }
}
