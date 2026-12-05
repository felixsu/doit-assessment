package com.example.cil.canonical;

/**
 * Business-level stage of a Deal. Each company's own pipeline stages map onto this list.
 * {@code Unmapped} means the sales system sent a stage with no canonical mapping yet; the raw
 * value is kept in the Deal's extensions.
 */
public enum DealStage {
    Discovery,
    Qualification,
    Proposal,
    Negotiation,
    ClosedWon,
    ClosedLost,
    Unmapped
}
