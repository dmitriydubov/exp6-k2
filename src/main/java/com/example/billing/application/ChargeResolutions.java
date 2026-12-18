package com.example.billing.application;

import com.example.billing.domain.PaymentStatus;
import com.example.billing.domain.Resolution;
import java.util.Optional;

/**
 * Maps gateway answers and webhook events about a charge to the outcome of a pending payment.
 */
public final class ChargeResolutions {

    private static final Resolution<PaymentStatus> STILL_PENDING = new Resolution<>(PaymentStatus.PENDING, null, null);
    private static final Resolution<PaymentStatus> NOT_CHARGED =
            new Resolution<>(PaymentStatus.FAILED, null, "NOT_CHARGED");

    private ChargeResolutions() {
    }

    public static Resolution<PaymentStatus> ofCharge(GatewayReply<ChargeReceipt> reply) {
        return switch (reply.kind()) {
            case ACCEPTED -> ofReceipt(reply.receipt().orElseThrow());
            case REJECTED -> new Resolution<>(PaymentStatus.FAILED, null, "GATEWAY_REJECTED:" + reply.httpStatus());
            case NOT_FOUND, UNAVAILABLE -> STILL_PENDING;
        };
    }

    public static Optional<Resolution<PaymentStatus>> ofStatusQuery(GatewayReply<ChargeReceipt> reply) {
        return switch (reply.kind()) {
            case ACCEPTED -> reply.receipt().map(ChargeResolutions::ofReceipt).filter(ChargeResolutions::isFinal);
            case NOT_FOUND -> Optional.of(NOT_CHARGED);
            case REJECTED, UNAVAILABLE -> Optional.empty();
        };
    }

    public static Resolution<PaymentStatus> ofEvent(ChargeEvent event) {
        return switch (event.type()) {
            case SUCCEEDED -> new Resolution<>(PaymentStatus.SUCCEEDED, event.chargeId(), null);
            case DECLINED -> declined(event.chargeId(), event.declineCode());
        };
    }

    private static Resolution<PaymentStatus> ofReceipt(ChargeReceipt receipt) {
        return switch (receipt.status()) {
            case SUCCEEDED -> new Resolution<>(PaymentStatus.SUCCEEDED, receipt.chargeId(), null);
            case PENDING -> new Resolution<>(PaymentStatus.PENDING, receipt.chargeId(), null);
            case DECLINED -> declined(receipt.chargeId(), receipt.declineCode());
        };
    }

    private static Resolution<PaymentStatus> declined(String chargeId, String declineCode) {
        return new Resolution<>(PaymentStatus.FAILED, chargeId, "DECLINED:" + declineCode);
    }

    private static boolean isFinal(Resolution<PaymentStatus> resolution) {
        return resolution.status() != PaymentStatus.PENDING;
    }
}
