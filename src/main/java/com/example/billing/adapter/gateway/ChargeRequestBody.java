package com.example.billing.adapter.gateway;

/**
 * Body of {@code POST /v1/charges}.
 */
public record ChargeRequestBody(
        String merchantReference,
        String amount,
        String currency,
        String description
) {
}
