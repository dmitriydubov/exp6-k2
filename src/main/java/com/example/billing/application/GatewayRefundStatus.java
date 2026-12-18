package com.example.billing.application;

import com.example.billing.domain.RefundStatus;

/**
 * Refund status the gateway reports, with the refund status it leads to.
 */
public enum GatewayRefundStatus {
    SUCCEEDED(RefundStatus.SUCCEEDED),
    FAILED(RefundStatus.FAILED);

    private final RefundStatus refundStatus;

    GatewayRefundStatus(RefundStatus refundStatus) {
        this.refundStatus = refundStatus;
    }

    public RefundStatus refundStatus() {
        return refundStatus;
    }
}
