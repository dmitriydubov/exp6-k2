package com.example.billing.domain;

import java.time.Instant;
import java.util.Map;

/**
 * Integration event recorded in the same transaction as the state change it announces; payload values are strings
 * in the order of the event contract.
 */
public record OutboxEvent(
        String id,
        String aggregateType,
        String aggregateId,
        String eventType,
        Map<String, String> payload,
        Instant createdAt
) {
}
