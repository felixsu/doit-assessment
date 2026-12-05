package com.example.cil.port;

/** A vendor record found by a business-key lookup. */
public record VendorMatch(String nativeId, OrganizationSnapshot organization) {
}
