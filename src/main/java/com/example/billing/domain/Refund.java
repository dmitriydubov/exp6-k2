package com.example.billing.domain;

import java.time.Instant;

/**
 * Partial or full return of a succeeded payment; {@code gatewayRefundId} and {@code failureReason} are {@code null}
 * until the gateway reports them.
 */
public record Refund(
        String id,
        String paymentId,
        String idempotencyKey,
        Money amount,
        RefundStatus status,
        String gatewayRefundId,
        String failureReason,
        Instant createdAt,
        Instant updatedAt
) {
}
