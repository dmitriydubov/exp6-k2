package com.example.billing.application;

public record WebhookReceipt(
        String eventId,
        WebhookOutcome outcome
) {
}
