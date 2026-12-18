package com.example.billing.domain;

import java.time.Instant;

/**
 * Pure rules of a refund: resolving a pending refund by the gateway's answer.
 */
public final class RefundLifecycle {

    private RefundLifecycle() {
    }

    public static Refund resolve(Refund pending, Resolution<RefundStatus> resolution, Instant now) {
        return new Refund(pending.id(), pending.paymentId(), pending.idempotencyKey(), pending.amount(),
                resolution.status(), resolution.gatewayId(), resolution.failureReason(), pending.createdAt(), now);
    }
}
