package com.example.billing.application;

import java.time.Instant;

/**
 * Validated webhook notification about a charge; {@code declineCode} is empty when absent.
 */
public record ChargeEvent(
        String eventId,
        ChargeEventType type,
        String chargeId,
        String merchantReference,
        Instant occurredAt,
        String declineCode
) {
}
