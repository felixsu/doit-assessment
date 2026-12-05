package com.example.cil.adapter.hubspot;

import com.example.cil.canonical.Industry;
import com.example.cil.canonical.LifecycleStage;
import com.example.cil.canonical.MatchingKeys;
import com.example.cil.port.OrganizationSnapshot;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * HubSpot to and from canonical (DESIGN.md 3.3). Property names and values are assumed from
 * HubSpot's CRM v3 API [verify].
 */
final class HubSpotMapper {
    static final String NAMESPACE = "marketing.hubspot";

    static final String NAME = "name";
    static final String DOMAIN = "domain";
    static final String INDUSTRY = "industry";
    static final String LIFECYCLE = "lifecyclestage";
    static final List<String> PROPERTIES = List.of(NAME, DOMAIN, INDUSTRY, LIFECYCLE);

    /** HubSpot's default lifecycle order. Moving backward needs the property cleared first. */
    static final List<String> LIFECYCLE_ORDER = List.of(
            "subscriber", "lead", "marketingqualifiedlead", "salesqualifiedlead", "opportunity", "customer",
            "evangelist", "other");

    private static final Map<String, LifecycleStage> LIFECYCLE_IN = Map.of(
            "subscriber", LifecycleStage.Prospect,           // lossy: subscriber and lead both become Prospect
            "lead", LifecycleStage.Prospect,
            "marketingqualifiedlead", LifecycleStage.MarketingQualified,
            "salesqualifiedlead", LifecycleStage.SalesQualified,
            "opportunity", LifecycleStage.Opportunity,
            "customer", LifecycleStage.Customer,
            "evangelist", LifecycleStage.Customer);          // lossy: no canonical value, flag kept in extensions

    private static final Map<LifecycleStage, String> LIFECYCLE_OUT = Map.of(
            LifecycleStage.Prospect, "lead",
            LifecycleStage.MarketingQualified, "marketingqualifiedlead",
            LifecycleStage.SalesQualified, "salesqualifiedlead",
            LifecycleStage.Opportunity, "opportunity",
            LifecycleStage.Customer, "customer",
            LifecycleStage.FormerCustomer, "other",          // lossy: no HubSpot value
            LifecycleStage.Disqualified, "other");           // lossy: no HubSpot value

    /** Assumed HubSpot industry values [verify]. Lossy: many to one. */
    private static final Map<String, Industry> INDUSTRY_IN = Map.ofEntries(
            Map.entry("COMPUTER_SOFTWARE", Industry.Technology),
            Map.entry("INFORMATION_TECHNOLOGY_AND_SERVICES", Industry.Technology),
            Map.entry("INTERNET", Industry.Technology),
            Map.entry("TELECOMMUNICATIONS", Industry.Technology),
            Map.entry("BANKING", Industry.FinancialServices),
            Map.entry("FINANCIAL_SERVICES", Industry.FinancialServices),
            Map.entry("INSURANCE", Industry.FinancialServices),
            Map.entry("HOSPITAL_HEALTH_CARE", Industry.Healthcare),
            Map.entry("MEDICAL_DEVICES", Industry.Healthcare),
            Map.entry("PHARMACEUTICALS", Industry.Healthcare),
            Map.entry("MACHINERY", Industry.Manufacturing),
            Map.entry("INDUSTRIAL_AUTOMATION", Industry.Manufacturing),
            Map.entry("AUTOMOTIVE", Industry.Manufacturing),
            Map.entry("RETAIL", Industry.Retail),
            Map.entry("CONSUMER_GOODS", Industry.Retail),
            Map.entry("EDUCATION_MANAGEMENT", Industry.Education),
            Map.entry("HIGHER_EDUCATION", Industry.Education),
            Map.entry("GOVERNMENT_ADMINISTRATION", Industry.PublicSector),
            Map.entry("MANAGEMENT_CONSULTING", Industry.ProfessionalServices),
            Map.entry("LEGAL_SERVICES", Industry.ProfessionalServices),
            Map.entry("ACCOUNTING", Industry.ProfessionalServices));

    private static final Map<Industry, String> INDUSTRY_OUT = Map.of(
            Industry.Technology, "INFORMATION_TECHNOLOGY_AND_SERVICES",
            Industry.FinancialServices, "FINANCIAL_SERVICES",
            Industry.Healthcare, "HOSPITAL_HEALTH_CARE",
            Industry.Manufacturing, "MACHINERY",
            Industry.Retail, "RETAIL",
            Industry.Education, "EDUCATION_MANAGEMENT",
            Industry.PublicSector, "GOVERNMENT_ADMINISTRATION",
            Industry.ProfessionalServices, "MANAGEMENT_CONSULTING");

    private HubSpotMapper() {
    }

    /**
     * HubSpot lifecycle value to canonical, or null when it has no canonical meaning
     * ({@code other}, or a custom stage). Null is never guessed into a stage.
     */
    static LifecycleStage toCanonicalLifecycle(String value) {
        return value == null ? null : LIFECYCLE_IN.get(value);
    }

    static String toHubSpotLifecycle(LifecycleStage stage) {
        return LIFECYCLE_OUT.get(stage);
    }

    static Industry toCanonicalIndustry(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return INDUSTRY_IN.getOrDefault(value, Industry.Unmapped);
    }

    static String toHubSpotIndustry(Industry industry) {
        return industry == null ? null : INDUSTRY_OUT.get(industry);
    }

    /** True when HubSpot needs the lifecycle cleared before moving from {@code current} to {@code target}. */
    static boolean isBackwardMove(String current, String target) {
        if (current == null || target == null) {
            return false; // List.of(...).indexOf(null) throws; an empty stage can move anywhere
        }
        int from = LIFECYCLE_ORDER.indexOf(current);
        int to = LIFECYCLE_ORDER.indexOf(target);
        return from >= 0 && to >= 0 && to < from;
    }

    static OrganizationSnapshot toOrganization(HubSpotDtos.Company c) {
        Map<String, Object> ext = new LinkedHashMap<>();
        String rawLifecycle = c.prop(LIFECYCLE);
        LifecycleStage lifecycle = toCanonicalLifecycle(rawLifecycle);
        if (rawLifecycle != null && (lifecycle == null || !rawLifecycle.equals(toHubSpotLifecycle(lifecycle)))) {
            ext.put(LIFECYCLE, rawLifecycle);
        }
        if ("evangelist".equals(rawLifecycle)) {
            ext.put("evangelist", true);
        }
        String rawIndustry = c.prop(INDUSTRY);
        Industry industry = toCanonicalIndustry(rawIndustry);
        if (industry != null && !rawIndustry.equals(toHubSpotIndustry(industry))) {
            ext.put(INDUSTRY, rawIndustry);
        }
        return new OrganizationSnapshot(c.prop(NAME), MatchingKeys.domain(c.prop(DOMAIN)), industry, lifecycle,
                ext.isEmpty() ? Map.of() : Map.of(NAMESPACE, ext));
    }
}
