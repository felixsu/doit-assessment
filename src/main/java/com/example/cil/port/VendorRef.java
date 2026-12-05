package com.example.cil.port;

/** A record in a connected system: its role and its opaque native id. Stored only in the xref. */
public record VendorRef(SystemRole role, String nativeId) {
}
