package com.example.billing.application;

import com.example.billing.domain.PaymentStatus;

/**
 * Charge status the gateway reports, with the payment status it leads to.
 */
public enum GatewayChargeStatus {
    SUCCEEDED(PaymentStatus.SUCCEEDED),
    PENDING(PaymentStatus.PENDING),
    DECLINED(PaymentStatus.FAILED);

    private final PaymentStatus paymentStatus;

    GatewayChargeStatus(PaymentStatus paymentStatus) {
        this.paymentStatus = paymentStatus;
    }

    public PaymentStatus paymentStatus() {
        return paymentStatus;
    }
}
