package com.example.billing.application;

import java.util.ArrayList;
import java.util.List;

/**
 * Publisher double: records published events and fails once on a chosen event.
 */
public final class RecordingOutboxPublisher implements OutboxPublisher {

    private final List<OutboxRecord> published = new ArrayList<>();
    private String failOnEventId = "";

    @Override
    public void publish(OutboxRecord record) {
        if (record.event().id().equals(failOnEventId)) {
            failOnEventId = "";
            throw new IllegalStateException("broker unavailable");
        }
        published.add(record);
    }

    public void failOnceOn(String eventId) {
        this.failOnEventId = eventId;
    }

    public List<OutboxRecord> published() {
        return List.copyOf(published);
    }
}
