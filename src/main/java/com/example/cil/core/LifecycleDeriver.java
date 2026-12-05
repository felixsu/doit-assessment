package com.example.cil.core;

import com.example.cil.canonical.DealOutcome;
import com.example.cil.canonical.LifecycleStage;
import java.util.Collection;

/**
 * The core rule from DESIGN.md 3.2, as a pure function.
 *
 * <ul>
 *   <li>Any Won Deal gives Customer. Otherwise any Open Deal gives Opportunity.</li>
 *   <li>Automatic moves only go forward.</li>
 *   <li>Exception, driven by an explicit fact: when the last Open Deal is lost, an Organization
 *       at Opportunity falls back to SalesQualified. A Lost Deal never removes Customer.</li>
 * </ul>
 * Person-based stages are cut from the slice, so with no deal facts the stage is kept.
 */
public final class LifecycleDeriver {

    public record Derivation(LifecycleStage stage, String reason) {
    }

    private LifecycleDeriver() {
    }

    public static Derivation derive(LifecycleStage current, Collection<DealOutcome> dealOutcomes) {
        boolean anyWon = dealOutcomes.contains(DealOutcome.Won);
        boolean anyOpen = dealOutcomes.contains(DealOutcome.Open);
        boolean anyLost = dealOutcomes.contains(DealOutcome.Lost);

        LifecycleStage candidate = anyWon ? LifecycleStage.Customer
                : anyOpen ? LifecycleStage.Opportunity
                : null;
        if (candidate != null && candidate.rank() >= current.rank()) {
            return new Derivation(candidate, candidate == LifecycleStage.Customer ? "DealWon" : "DealOpen");
        }
        if (current == LifecycleStage.Opportunity && !anyOpen && anyLost) {
            return new Derivation(LifecycleStage.SalesQualified, "LastOpenDealLost");
        }
        return new Derivation(current, "NoNewFact");
    }

    /** Marketing's broader "customer": v1 can only see Won Deals (DESIGN.md 3.2). */
    public static boolean hasPurchased(Collection<DealOutcome> dealOutcomes) {
        return dealOutcomes.contains(DealOutcome.Won);
    }
}
