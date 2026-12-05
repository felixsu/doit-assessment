package com.example.cil.core;

import static com.example.cil.canonical.DealOutcome.Lost;
import static com.example.cil.canonical.DealOutcome.Open;
import static com.example.cil.canonical.DealOutcome.Won;
import static com.example.cil.canonical.LifecycleStage.Customer;
import static com.example.cil.canonical.LifecycleStage.Disqualified;
import static com.example.cil.canonical.LifecycleStage.FormerCustomer;
import static com.example.cil.canonical.LifecycleStage.MarketingQualified;
import static com.example.cil.canonical.LifecycleStage.Opportunity;
import static com.example.cil.canonical.LifecycleStage.Prospect;
import static com.example.cil.canonical.LifecycleStage.SalesQualified;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LifecycleDeriverTest {

    @Test
    void wonDealGivesCustomer() {
        assertThat(LifecycleDeriver.derive(Prospect, List.of(Won)).stage()).isEqualTo(Customer);
        assertThat(LifecycleDeriver.derive(Opportunity, List.of(Won, Lost, Open)).stage()).isEqualTo(Customer);
    }

    @Test
    void openDealGivesOpportunity() {
        assertThat(LifecycleDeriver.derive(MarketingQualified, List.of(Open)).stage()).isEqualTo(Opportunity);
    }

    @Test
    @DisplayName("Forward only: an open deal never moves a Customer back to Opportunity")
    void forwardOnly() {
        assertThat(LifecycleDeriver.derive(Customer, List.of(Open)).stage()).isEqualTo(Customer);
    }

    @Test
    @DisplayName("Last open deal lost: Opportunity falls back to SalesQualified")
    void lastOpenDealLost() {
        var d = LifecycleDeriver.derive(Opportunity, List.of(Lost));
        assertThat(d.stage()).isEqualTo(SalesQualified);
        assertThat(d.reason()).isEqualTo("LastOpenDealLost");
    }

    @Test
    @DisplayName("A lost deal never removes Customer, and never lowers a stage below Opportunity")
    void lostNeverRemovesCustomer() {
        assertThat(LifecycleDeriver.derive(Customer, List.of(Lost)).stage()).isEqualTo(Customer);
        assertThat(LifecycleDeriver.derive(MarketingQualified, List.of(Lost)).stage()).isEqualTo(MarketingQualified);
    }

    @Test
    void noFactsKeepsStage() {
        assertThat(LifecycleDeriver.derive(Prospect, List.of()).stage()).isEqualTo(Prospect);
    }

    @Test
    @DisplayName("Stages outside the order: a former customer or disqualified org with a new deal moves on")
    void outsideTheOrder() {
        assertThat(LifecycleDeriver.derive(FormerCustomer, List.of(Open)).stage()).isEqualTo(Opportunity);
        assertThat(LifecycleDeriver.derive(Disqualified, List.of(Won)).stage()).isEqualTo(Customer);
        assertThat(LifecycleDeriver.derive(FormerCustomer, List.of()).stage()).isEqualTo(FormerCustomer);
    }

    @Test
    void hasPurchasedEqualsAnyWonDealInV1() {
        assertThat(LifecycleDeriver.hasPurchased(List.of(Lost, Won))).isTrue();
        assertThat(LifecycleDeriver.hasPurchased(List.of(Open))).isFalse();
    }
}
