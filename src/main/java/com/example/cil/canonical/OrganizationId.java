package com.example.cil.canonical;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/** PBC-issued identifier of a Organization. Never a vendor ID. */
public record OrganizationId(@JsonValue String value) {

    @JsonCreator
    public OrganizationId {
        CanonicalId.requireValid("org", value);
    }

    public static OrganizationId newId() {
        return new OrganizationId(CanonicalId.newValue("org"));
    }

    @Override
    public String toString() {
        return value;
    }
}
