package com.example.billing.application;

import java.util.Arrays;
import java.util.Optional;

/**
 * Webhook event types the service accepts, with their wire names.
 */
public enum ChargeEventType {
    SUCCEEDED("charge.succeeded"),
    DECLINED("charge.declined");

    private final String wireName;

    ChargeEventType(String wireName) {
        this.wireName = wireName;
    }

    public String wireName() {
        return wireName;
    }

    public static Optional<ChargeEventType> fromWireName(String raw) {
        return Arrays.stream(values()).filter(type -> type.wireName.equals(raw)).findAny();
    }
}
