package com.example.billing.application;

import java.time.Clock;

/**
 * Hands unpublished outbox events to the publisher in write order, outside any transaction, and marks each one
 * published after the publisher accepted it. A publisher failure stops the batch at that event; the next run
 * starts from it.
 */
public class OutboxRelay {

    static final int BATCH_LIMIT = 100;

    private final OutboxRepository outbox;
    private final OutboxPublisher publisher;
    private final Clock clock;

    public OutboxRelay(OutboxRepository outbox, OutboxPublisher publisher, Clock clock) {
        this.outbox = outbox;
        this.publisher = publisher;
        this.clock = clock;
    }

    public void publishPending() {
        for (OutboxRecord record : outbox.findUnpublished(BATCH_LIMIT)) {
            publisher.publish(record);
            outbox.markPublished(record.event().id(), clock.instant());
        }
    }
}
