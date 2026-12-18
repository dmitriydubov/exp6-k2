package com.example.billing.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Reconciliation of stuck payments and refunds ({@code billing.payments.*}).
 */
@ConfigurationProperties("billing.payments")
public record PaymentProperties(
        Duration stuckAfter,
        Duration reconcileInterval
) {
}
