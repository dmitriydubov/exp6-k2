package com.example.billing.application;

/**
 * Webhook body fields as sent, before validation.
 */
public record WebhookBody(
        String eventId,
        String type,
        String chargeId,
        String merchantReference,
        String occurredAt,
        String declineCode
) {
}
