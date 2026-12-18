package com.example.billing.application;

import com.example.billing.domain.OutboxEvent;
import java.time.Instant;
import java.util.List;

public interface OutboxRepository {

    void append(OutboxEvent event);

    List<OutboxRecord> findUnpublished(int limit);

    void markPublished(String id, Instant publishedAt);
}
