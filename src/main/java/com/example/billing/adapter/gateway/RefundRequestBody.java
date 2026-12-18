package com.example.billing.adapter.gateway;

/**
 * Body of {@code POST /v1/refunds}.
 */
public record RefundRequestBody(
        String chargeId,
        String merchantReference,
        String amount
) {
}
