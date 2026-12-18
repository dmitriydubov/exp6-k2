package com.example.billing.application;

import com.example.billing.domain.OutboxEvent;
import java.time.Clock;
import java.util.Map;

/**
 * Appends integration events to the outbox inside the caller's transaction.
 */
public class OutboxService {

    private final OutboxRepository outbox;
    private final IdGenerator ids;
    private final Clock clock;

    public OutboxService(OutboxRepository outbox, IdGenerator ids, Clock clock) {
        this.outbox = outbox;
        this.ids = ids;
        this.clock = clock;
    }

    public void append(String aggregateType, String aggregateId, String eventType, Map<String, String> payload) {
        outbox.append(new OutboxEvent(ids.nextId(), aggregateType, aggregateId, eventType, payload, clock.instant()));
    }
}
