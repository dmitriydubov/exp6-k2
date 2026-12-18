package com.example.billing.adapter.persistence;

import com.example.billing.application.ChargeEvent;
import com.example.billing.application.GatewayEventRepository;
import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Relational store of accepted webhook events; the {@code event_id} key rejects a second delivery.
 */
@Repository
public class JdbcGatewayEventRepository implements GatewayEventRepository {

    private final JdbcClient jdbc;

    public JdbcGatewayEventRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean insertIfAbsent(ChargeEvent event, Instant receivedAt) {
        return JdbcRepositorySupport.tryInsertRow(jdbc, "payment_gateway_events",
                "event_id, event_type, merchant_reference, charge_id, occurred_at, received_at",
                event.eventId(),
                event.type().wireName(),
                event.merchantReference(),
                event.chargeId(),
                JdbcRepositorySupport.toUtc(event.occurredAt()),
                JdbcRepositorySupport.toUtc(receivedAt));
    }
}
