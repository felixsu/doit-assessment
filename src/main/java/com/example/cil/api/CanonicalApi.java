package com.example.cil.api;

import com.example.cil.canonical.Organization;
import com.example.cil.canonical.OrganizationId;
import com.example.cil.canonical.MatchingKeys;
import com.example.cil.store.OrganizationStore;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The public read API. Canonical model only: no vendor ids or names appear here. */
@RestController
@RequestMapping("/v1/organizations")
public class CanonicalApi {
    private final OrganizationStore organizations;

    public CanonicalApi(OrganizationStore organizations) {
        this.organizations = organizations;
    }

    @GetMapping("/{id}")
    public ResponseEntity<Organization> get(@PathVariable String id) {
        OrganizationId orgId;
        try {
            orgId = new OrganizationId(id);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.of(organizations.find(orgId));
    }

    @GetMapping(params = "domain")
    public ResponseEntity<Organization> byDomain(@RequestParam String domain) {
        String key = MatchingKeys.domain(domain);
        return key == null ? ResponseEntity.notFound().build() : ResponseEntity.of(organizations.findByDomain(key));
    }
}
