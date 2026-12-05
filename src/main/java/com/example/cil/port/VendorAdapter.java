package com.example.cil.port;

import java.util.List;
import java.util.Optional;

/**
 * The common interface every connected system is reached through. Implementations translate
 * between the vendor's API and canonical terms; nothing vendor-shaped crosses this interface.
 * Methods throw {@link VendorException} subclasses on failure.
 */
public interface VendorAdapter {

    SystemRole role();

    /** Short system name for audit display, for example {@code salesforce}. */
    String systemName();

    Optional<OrganizationSnapshot> readOrganization(String nativeId);

    /** Records whose normalised primary domain equals {@code domain}. */
    List<VendorMatch> findOrganizationsByDomain(String domain);

    /**
     * Partial update: writes only the fields in the patch. Returns false, writing nothing, when
     * the record already holds every value in the patch.
     */
    boolean updateOrganization(String nativeId, OrganizationPatch patch);
}
