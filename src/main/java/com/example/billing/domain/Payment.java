package com.example.billing.domain;

import java.time.Instant;

/**
 * Charge of an invoice's full total through the payment gateway; {@code chargeId} and {@code failureReason} are
 * {@code null} until the gateway reports them.
 */
public record Payment(
        String id,
        String invoiceId,
        String accountId,
        String idempotencyKey,
        Money amount,
        Money refundedAmount,
        PaymentStatus status,
        String chargeId,
        String failureReason,
        int attempts,
        Instant createdAt,
        Instant updatedAt
) {
}
