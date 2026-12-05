package com.example.cil.api;

import com.example.cil.port.VendorException;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * A vendor failure while handling an inbound change rolls the change back and answers 503, so
 * the sender redelivers (HubSpot retries webhooks; a CDC subscriber would not advance its replay id).
 */
@RestControllerAdvice
public class VendorErrorHandler {

    @ExceptionHandler(VendorException.class)
    public ResponseEntity<Map<String, Object>> vendorFailure(VendorException e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of(
                "error", e.getClass().getSimpleName(),
                "message", e.getMessage(),
                "effect", "change not applied; will be processed on redelivery"));
    }
}
