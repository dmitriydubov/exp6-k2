package com.example.billing.application;

/**
 * Record written by an idempotent request; {@code replayed} marks a repeat that returned the stored record.
 *
 * @param <T> record type
 */
public record IdempotentResult<T>(
        T record,
        boolean replayed
) {
}
