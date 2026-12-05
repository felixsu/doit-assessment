package com.example.cil.port;

import com.example.cil.canonical.DealOutcome;
import com.example.cil.canonical.DealStage;
import java.util.Map;

/** What the sales system holds for a deal, in canonical terms. */
public record DealSnapshot(DealStage stage, DealOutcome outcome, Map<String, Map<String, Object>> extensions) {

    public DealSnapshot {
        extensions = extensions == null ? Map.of() : Map.copyOf(extensions);
    }
}
