package com.example.billing.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Outbox publication ({@code billing.outbox.*}).
 */
@ConfigurationProperties("billing.outbox")
public record OutboxProperties(
        Duration publishInterval
) {
}
