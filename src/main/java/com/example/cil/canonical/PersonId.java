package com.example.cil.canonical;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/** PBC-issued identifier of a Person. Never a vendor ID. */
public record PersonId(@JsonValue String value) {

    @JsonCreator
    public PersonId {
        CanonicalId.requireValid("person", value);
    }

    public static PersonId newId() {
        return new PersonId(CanonicalId.newValue("person"));
    }

    @Override
    public String toString() {
        return value;
    }
}
