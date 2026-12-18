package com.example.billing.application;

import com.example.billing.domain.OutboxEvent;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Outbox events with a write sequence and publication moments.
 */
public final class InMemoryOutboxRepository implements OutboxRepository {

    private final List<OutboxRecord> rows = new ArrayList<>();
    private final Map<String, Instant> publishedAt = new LinkedHashMap<>();

    @Override
    public void append(OutboxEvent event) {
        rows.add(new OutboxRecord(rows.size() + 1L, event));
    }

    @Override
    public List<OutboxRecord> findUnpublished(int limit) {
        return rows.stream().filter(r -> !publishedAt.containsKey(r.event().id())).limit(limit).toList();
    }

    @Override
    public void markPublished(String id, Instant at) {
        publishedAt.putIfAbsent(id, at);
    }

    public List<OutboxEvent> events() {
        return rows.stream().map(OutboxRecord::event).toList();
    }

    public Map<String, Instant> publishedAt() {
        return Map.copyOf(publishedAt);
    }
}
