package com.example.billing.adapter.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Queries and writes of a table whose rows map to one record type and carry a write order {@code seq}; writes bind
 * named parameters to the record's components.
 *
 * @param <T> record type
 */
final class RecordTable<T> {

    private final JdbcClient jdbc;
    private final String select;
    private final JdbcRepositorySupport.RowReader<T> reader;

    RecordTable(JdbcClient jdbc, String select, JdbcRepositorySupport.RowReader<T> reader) {
        this.jdbc = jdbc;
        this.select = select;
        this.reader = reader;
    }

    Optional<T> one(String condition, Map<String, Object> params) {
        return JdbcRepositorySupport.queryOptional(jdbc, select + " WHERE " + condition, params, reader);
    }

    List<T> list(String condition, Map<String, Object> params) {
        return JdbcRepositorySupport.queryList(jdbc, select + " WHERE " + condition, params, reader);
    }

    List<T> pendingCreatedUntil(Instant createdNotAfter, int limit) {
        return list("status = 'PENDING' AND created_at <= :cutoff ORDER BY seq LIMIT :limit",
                JdbcRepositorySupport.params("cutoff", JdbcRepositorySupport.toUtc(createdNotAfter), "limit", limit));
    }

    int write(String sql, T record) {
        return jdbc.sql(sql).paramSource(new RecordParameterSource(record)).update();
    }
}
