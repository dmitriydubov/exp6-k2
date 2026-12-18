package com.example.billing.adapter.outbox;

import com.example.billing.application.OutboxPublisher;
import com.example.billing.application.OutboxRecord;
import com.example.billing.domain.OutboxEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * Publishes outbox events to the service log; the payload holds identifiers, codes and amounts only.
 */
public class LoggingOutboxPublisher implements OutboxPublisher {

    private static final Logger LOG = LoggerFactory.getLogger(LoggingOutboxPublisher.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Override
    public void publish(OutboxRecord record) {
        OutboxEvent event = record.event();
        LOG.info("Outbox event published: id={}, seq={}, eventType={}, aggregateType={}, aggregateId={}, payload={}",
                event.id(), record.seq(), event.eventType(), event.aggregateType(), event.aggregateId(),
                JSON.writeValueAsString(event.payload()));
    }
}
