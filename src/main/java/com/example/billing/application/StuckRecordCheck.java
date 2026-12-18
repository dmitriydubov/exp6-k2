package com.example.billing.application;

import java.util.Optional;

/**
 * Asks the gateway about one stuck record and records a final answer; empty when the record stays pending.
 *
 * @param <T> record type
 */
public interface StuckRecordCheck<T> {

    Optional<SettlementResult<T>> checkStatus(T stuck);

    boolean succeeded(T settled);
}
