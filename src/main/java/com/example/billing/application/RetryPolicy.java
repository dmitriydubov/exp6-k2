package com.example.billing.application;

import java.time.Duration;

/**
 * Gateway calls per operation (the first one and the repeats) and the pause before the second call; each next pause
 * doubles.
 */
public record RetryPolicy(
        int maxAttempts,
        Duration initialBackoff
) {
}
