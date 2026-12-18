package com.example.billing.application;

import java.time.Instant;

public interface GatewayEventRepository {

    boolean insertIfAbsent(ChargeEvent event, Instant receivedAt);
}
