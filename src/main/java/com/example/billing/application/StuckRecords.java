package com.example.billing.application;

import java.time.Instant;
import java.util.List;

/**
 * Records left in {@code PENDING}, oldest first.
 *
 * @param <T> record type
 */
public interface StuckRecords<T> {

    List<T> findStuck(Instant createdNotAfter, int limit);
}
