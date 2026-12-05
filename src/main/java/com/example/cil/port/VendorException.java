package com.example.cil.port;

import java.time.Duration;

/** A failed call to a connected system, classified so the dispatcher knows whether to retry. */
public sealed class VendorException extends RuntimeException
        permits VendorException.RateLimited, VendorException.Transient, VendorException.Permanent {

    protected VendorException(String message, Throwable cause) {
        super(message, cause);
    }

    /** The vendor asked us to slow down. {@code retryAfter} is null when it gave no hint. */
    public static final class RateLimited extends VendorException {
        private final Duration retryAfter;

        public RateLimited(String message, Duration retryAfter) {
            super(message, null);
            this.retryAfter = retryAfter;
        }

        public Duration retryAfter() {
            return retryAfter;
        }
    }

    /** Timeout, connection failure or 5xx: worth retrying. */
    public static final class Transient extends VendorException {
        public Transient(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** Validation error or other 4xx: retrying will not help, goes straight to dead letter. */
    public static final class Permanent extends VendorException {
        public Permanent(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
