package com.example.billing.application;

/**
 * Refund as the gateway reports it.
 */
public record RefundReceipt(
        String refundId,
        GatewayRefundStatus status
) {
}
