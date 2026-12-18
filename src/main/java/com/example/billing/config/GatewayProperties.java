package com.example.billing.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * Settings of the payment gateway client and of the webhook signature and body size checks
 * ({@code billing.gateway.*}).
 */
@ConfigurationProperties("billing.gateway")
public record GatewayProperties(
        String baseUrl,
        Duration connectTimeout,
        Duration readTimeout,
        int maxAttempts,
        Duration initialBackoff,
        String currency,
        String webhookSecret,
        Duration signatureTolerance,
        DataSize webhookMaxBodySize
) {

    @Override
    public String toString() {
        return "GatewayProperties[baseUrl=" + baseUrl + ", connectTimeout=" + connectTimeout
                + ", readTimeout=" + readTimeout + ", maxAttempts=" + maxAttempts
                + ", initialBackoff=" + initialBackoff + ", currency=" + currency
                + ", signatureTolerance=" + signatureTolerance + ", webhookMaxBodySize=" + webhookMaxBodySize + "]";
    }
}
