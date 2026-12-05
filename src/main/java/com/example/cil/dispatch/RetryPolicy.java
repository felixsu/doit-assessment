package com.example.cil.dispatch;

import java.time.Duration;
import java.util.random.RandomGenerator;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Exponential backoff with jitter, honouring the vendor's Retry-After hint (DESIGN.md section 6).
 *
 * @param maxAttempts attempts before a message is dead-lettered
 * @param baseDelay   delay before the second attempt (before jitter)
 * @param maxDelay    cap on any single delay
 */
@ConfigurationProperties(prefix = "cil.retry")
public record RetryPolicy(int maxAttempts, Duration baseDelay, Duration maxDelay) {

    public RetryPolicy {
        if (maxAttempts < 1) {
            maxAttempts = 8;
        }
        baseDelay = baseDelay == null ? Duration.ofSeconds(1) : baseDelay;
        maxDelay = maxDelay == null ? Duration.ofMinutes(15) : maxDelay;
    }

    public boolean exhausted(int attemptsMade) {
        return attemptsMade >= maxAttempts;
    }

    /**
     * Delay before the next attempt after {@code attemptsMade} failed attempts: a random value
     * between half and all of {@code base * 2^(attemptsMade-1)}, capped, and never shorter than
     * the vendor's Retry-After.
     */
    public Duration nextDelay(int attemptsMade, Duration retryAfter, RandomGenerator random) {
        long exp = baseDelay.toMillis() << Math.min(Math.max(attemptsMade - 1, 0), 20);
        long capped = Math.min(exp, maxDelay.toMillis());
        long jittered = capped / 2 + (long) (random.nextDouble() * (capped - capped / 2));
        Duration delay = Duration.ofMillis(Math.max(jittered, 1));
        if (retryAfter != null && retryAfter.compareTo(delay) > 0) {
            return retryAfter.compareTo(maxDelay) > 0 ? maxDelay : retryAfter;
        }
        return delay;
    }
}
