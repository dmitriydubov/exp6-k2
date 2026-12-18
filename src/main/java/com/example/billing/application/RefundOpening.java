package com.example.billing.application;

import com.example.billing.domain.Refund;

/**
 * Refund recorded by an idempotent request together with the gateway charge it returns.
 */
public record RefundOpening(
        Refund refund,
        String chargeId,
        boolean replayed
) {
}
