package com.example.billing.application;

/**
 * Current state of a record after an attempt to resolve it; {@code applied} is {@code false} when another path had
 * already closed the record.
 *
 * @param <T> record type
 */
public record SettlementResult<T>(
        T record,
        boolean applied
) {
}
