package com.example.cil.canonical;

import java.time.Instant;

/** A Person's marketing consent and when it was last updated. Owned by the marketing system. */
public record Consent(ConsentStatus marketingEmail, Instant updatedAt) {
}
