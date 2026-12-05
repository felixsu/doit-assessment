package com.example.cil.dispatch;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Random;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RetryPolicyTest {
    private final RetryPolicy policy = new RetryPolicy(8, Duration.ofSeconds(1), Duration.ofMinutes(15));

    @Test
    @DisplayName("Backoff doubles per attempt with jitter between half and the full value")
    void exponentialWithJitter() {
        Random random = new Random(42);
        for (int attempt = 1; attempt <= 6; attempt++) {
            long full = 1000L << (attempt - 1);
            Duration d = policy.nextDelay(attempt, null, random);
            assertThat(d.toMillis()).isBetween(full / 2, full);
        }
    }

    @Test
    void cappedAtMaxDelay() {
        assertThat(policy.nextDelay(30, null, new Random(1))).isLessThanOrEqualTo(Duration.ofMinutes(15));
    }

    @Test
    @DisplayName("Never retries sooner than the vendor's Retry-After")
    void honoursRetryAfter() {
        assertThat(policy.nextDelay(1, Duration.ofSeconds(30), new Random(1))).isEqualTo(Duration.ofSeconds(30));
        assertThat(policy.nextDelay(1, Duration.ofHours(2), new Random(1))).isEqualTo(Duration.ofMinutes(15));
    }

    @Test
    void exhaustedAfterMaxAttempts() {
        assertThat(policy.exhausted(7)).isFalse();
        assertThat(policy.exhausted(8)).isTrue();
    }
}
