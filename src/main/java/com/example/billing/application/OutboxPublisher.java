package com.example.billing.application;

/**
 * Delivers an outbox event to other services; a failure leaves the event unpublished.
 */
public interface OutboxPublisher {

    void publish(OutboxRecord record);
}
