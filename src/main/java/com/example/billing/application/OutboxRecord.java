package com.example.billing.application;

import com.example.billing.domain.OutboxEvent;

/**
 * Stored outbox event with its write order.
 */
public record OutboxRecord(
        long seq,
        OutboxEvent event
) {
}
