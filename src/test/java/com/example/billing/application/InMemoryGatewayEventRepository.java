package com.example.billing.application;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Accepted webhook events keyed by {@code eventId}.
 */
public final class InMemoryGatewayEventRepository implements GatewayEventRepository {

    private final Map<String, Instant> received = new LinkedHashMap<>();

    @Override
    public boolean insertIfAbsent(ChargeEvent event, Instant receivedAt) {
        return received.putIfAbsent(event.eventId(), receivedAt) == null;
    }

    public Map<String, Instant> received() {
        return new LinkedHashMap<>(received);
    }
}
