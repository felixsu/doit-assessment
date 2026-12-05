package com.example.cil.ops;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Operator JSON API. GET endpoints back the read-only dashboard; replay is an internal action
 * for the engineering on-call and is not reachable with the guest login.
 */
@RestController
public class OpsApi {
    private final OpsService ops;

    public OpsApi(OpsService ops) {
        this.ops = ops;
    }

    @GetMapping("/v1/ops/summary")
    public OpsService.Summary summary() {
        return ops.summary();
    }

    @GetMapping("/v1/ops/records/{idOrDomain}/history")
    public ResponseEntity<OpsService.RecordHistory> history(@PathVariable String idOrDomain) {
        return ResponseEntity.of(ops.history(idOrDomain));
    }

    @PostMapping("/internal/ops/dead-letters/{id}/replay")
    public ResponseEntity<Void> replay(@PathVariable long id) {
        return ops.replay(id) ? ResponseEntity.accepted().build() : ResponseEntity.notFound().build();
    }
}
