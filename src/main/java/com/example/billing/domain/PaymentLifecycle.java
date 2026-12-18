package com.example.billing.domain;

import java.time.Instant;

/**
 * Pure rules of a payment: opening on the invoice total, resolving a pending charge and accumulating refunds.
 */
public final class PaymentLifecycle {

    private PaymentLifecycle() {
    }

    public static Payment open(String id, Invoice invoice, String idempotencyKey, Instant now) {
        return new Payment(id, invoice.id(), invoice.accountId(), idempotencyKey, invoice.total(), Money.ZERO,
                PaymentStatus.PENDING, null, null, 0, now, now);
    }

    public static Payment resolve(Payment pending, Resolution<PaymentStatus> resolution, int attempts, Instant now) {
        String chargeId = resolution.gatewayId() == null ? pending.chargeId() : resolution.gatewayId();
        return new Payment(pending.id(), pending.invoiceId(), pending.accountId(), pending.idempotencyKey(),
                pending.amount(), pending.refundedAmount(), resolution.status(), chargeId, resolution.failureReason(),
                attempts, pending.createdAt(), now);
    }

    public static Payment applyRefund(Payment payment, Money refundAmount, Instant now) {
        Money refunded = payment.refundedAmount().add(refundAmount);
        PaymentStatus status = refunded.equals(payment.amount())
                ? PaymentStatus.REFUNDED
                : PaymentStatus.PARTIALLY_REFUNDED;
        return new Payment(payment.id(), payment.invoiceId(), payment.accountId(), payment.idempotencyKey(),
                payment.amount(), refunded, status, payment.chargeId(), payment.failureReason(), payment.attempts(),
                payment.createdAt(), now);
    }

    public static boolean isRefundable(Payment payment) {
        return payment.status() == PaymentStatus.SUCCEEDED || payment.status() == PaymentStatus.PARTIALLY_REFUNDED;
    }

    public static Money refundableBalance(Payment payment, Money pendingRefunds) {
        return payment.amount().subtract(payment.refundedAmount()).subtract(pendingRefunds);
    }
}
