package com.example.billing.application;

/**
 * Charge as the gateway reports it; {@code declineCode} is empty when the gateway gave none.
 */
public record ChargeReceipt(
        String chargeId,
        GatewayChargeStatus status,
        String declineCode
) {
}
