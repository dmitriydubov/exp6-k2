package com.example.billing.application;

/**
 * Last gateway answer of an operation and the number of calls made for it.
 *
 * @param <T> receipt type
 */
public record Attempted<T>(
        GatewayReply<T> reply,
        int attempts
) {
}
