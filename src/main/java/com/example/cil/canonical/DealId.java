package com.example.cil.canonical;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/** PBC-issued identifier of a Deal. Never a vendor ID. */
public record DealId(@JsonValue String value) {

    @JsonCreator
    public DealId {
        CanonicalId.requireValid("deal", value);
    }

    public static DealId newId() {
        return new DealId(CanonicalId.newValue("deal"));
    }

    @Override
    public String toString() {
        return value;
    }
}
