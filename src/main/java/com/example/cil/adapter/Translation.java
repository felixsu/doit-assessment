package com.example.cil.adapter;

import com.example.cil.port.VendorChange;
import com.example.cil.port.VendorRef;
import java.util.List;

/**
 * Result of translating one inbound vendor delivery.
 *
 * @param changes       canonical changes to hand to the core
 * @param echoes        records whose change was caused by the PBC's own write (dropped, audited)
 * @param ignoredReason why nothing was produced, if so
 */
public record Translation(List<VendorChange> changes, List<VendorRef> echoes, String ignoredReason) {

    public Translation {
        changes = List.copyOf(changes);
        echoes = List.copyOf(echoes);
    }

    public static Translation ignored(String reason) {
        return new Translation(List.of(), List.of(), reason);
    }
}
