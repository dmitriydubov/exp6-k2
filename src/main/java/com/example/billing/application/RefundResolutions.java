package com.example.billing.application;

import com.example.billing.domain.RefundStatus;
import com.example.billing.domain.Resolution;
import java.util.Optional;

/**
 * Maps gateway answers about a refund to the outcome of a pending refund; empty means the refund stays pending.
 */
public final class RefundResolutions {

    private static final Resolution<RefundStatus> NOT_REFUNDED =
            new Resolution<>(RefundStatus.FAILED, null, "NOT_REFUNDED");

    private RefundResolutions() {
    }

    public static Optional<Resolution<RefundStatus>> ofRefund(GatewayReply<RefundReceipt> reply) {
        return switch (reply.kind()) {
            case ACCEPTED -> reply.receipt().map(RefundResolutions::ofReceipt);
            case REJECTED -> Optional.of(
                    new Resolution<>(RefundStatus.FAILED, null, "GATEWAY_REJECTED:" + reply.httpStatus()));
            case NOT_FOUND, UNAVAILABLE -> Optional.empty();
        };
    }

    public static Optional<Resolution<RefundStatus>> ofStatusQuery(GatewayReply<RefundReceipt> reply) {
        return switch (reply.kind()) {
            case ACCEPTED -> reply.receipt().map(RefundResolutions::ofReceipt);
            case NOT_FOUND -> Optional.of(NOT_REFUNDED);
            case REJECTED, UNAVAILABLE -> Optional.empty();
        };
    }

    private static Resolution<RefundStatus> ofReceipt(RefundReceipt receipt) {
        return switch (receipt.status()) {
            case SUCCEEDED -> new Resolution<>(RefundStatus.SUCCEEDED, receipt.refundId(), null);
            case FAILED -> new Resolution<>(RefundStatus.FAILED, receipt.refundId(), "FAILED");
        };
    }
}
