package com.example.billing.application;

import com.example.billing.domain.PaymentStatus;
import com.example.billing.domain.Resolution;

/**
 * Maps gateway answers and webhook events about a charge to the outcome of a pending payment: a charge the gateway
 * never created fails as {@code NOT_CHARGED}, a temporary failure leaves the payment pending.
 */
public final class ChargeResolutions {

    private static final Resolution<PaymentStatus> STILL_PENDING = new Resolution<>(PaymentStatus.PENDING, null, null);
    private static final Resolution<PaymentStatus> NOT_CHARGED =
            new Resolution<>(PaymentStatus.FAILED, null, "NOT_CHARGED");

    private ChargeResolutions() {
    }

    public static Resolution<PaymentStatus> of(GatewayReply<ChargeReceipt> reply) {
        return switch (reply.kind()) {
            case ACCEPTED -> ofReceipt(reply.receipt().orElseThrow());
            case REJECTED -> new Resolution<>(PaymentStatus.FAILED, null, "GATEWAY_REJECTED:" + reply.httpStatus());
            case NOT_FOUND -> NOT_CHARGED;
            case UNAVAILABLE -> STILL_PENDING;
        };
    }

    public static Resolution<PaymentStatus> ofEvent(ChargeEvent event) {
        return switch (event.type()) {
            case SUCCEEDED -> new Resolution<>(PaymentStatus.SUCCEEDED, event.chargeId(), null);
            case DECLINED -> declined(event.chargeId(), event.declineCode());
        };
    }

    private static Resolution<PaymentStatus> ofReceipt(ChargeReceipt receipt) {
        if (receipt.status() == GatewayChargeStatus.DECLINED) {
            return declined(receipt.chargeId(), receipt.declineCode());
        }
        return new Resolution<>(receipt.status().paymentStatus(), receipt.chargeId(), null);
    }

    private static Resolution<PaymentStatus> declined(String chargeId, String declineCode) {
        return new Resolution<>(PaymentStatus.FAILED, chargeId, "DECLINED:" + declineCode);
    }
}
