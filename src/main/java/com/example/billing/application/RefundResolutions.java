package com.example.billing.application;

import com.example.billing.domain.RefundStatus;
import com.example.billing.domain.Resolution;
import java.util.Optional;

/**
 * Maps gateway answers about a refund to the outcome of a pending refund: a refund the gateway never created fails
 * as {@code NOT_REFUNDED}; empty means the refund stays pending.
 */
public final class RefundResolutions {

    private static final Resolution<RefundStatus> NOT_REFUNDED =
            new Resolution<>(RefundStatus.FAILED, null, "NOT_REFUNDED");

    private RefundResolutions() {
    }

    public static Optional<Resolution<RefundStatus>> of(GatewayReply<RefundReceipt> reply) {
        return switch (reply.kind()) {
            case ACCEPTED -> reply.receipt().map(RefundResolutions::ofReceipt);
            case REJECTED -> Optional.of(
                    new Resolution<>(RefundStatus.FAILED, null, "GATEWAY_REJECTED:" + reply.httpStatus()));
            case NOT_FOUND -> Optional.of(NOT_REFUNDED);
            case UNAVAILABLE -> Optional.empty();
        };
    }

    private static Resolution<RefundStatus> ofReceipt(RefundReceipt receipt) {
        String failureReason = receipt.status() == GatewayRefundStatus.FAILED ? "FAILED" : null;
        return new Resolution<>(receipt.status().refundStatus(), receipt.refundId(), failureReason);
    }
}
