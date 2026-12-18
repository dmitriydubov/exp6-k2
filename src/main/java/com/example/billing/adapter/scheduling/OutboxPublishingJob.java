package com.example.billing.adapter.scheduling;

import com.example.billing.application.OutboxRelay;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Publishes pending outbox events every {@code billing.outbox.publish-interval}.
 */
@Component
public class OutboxPublishingJob {

    private final OutboxRelay relay;

    public OutboxPublishingJob(OutboxRelay relay) {
        this.relay = relay;
    }

    @Scheduled(fixedDelayString = "${billing.outbox.publish-interval}")
    public void run() {
        relay.publishPending();
    }
}
