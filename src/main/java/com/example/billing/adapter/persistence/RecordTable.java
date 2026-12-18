package com.example.billing.adapter.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Queries and writes of a table whose rows map to one record type; writes bind named parameters to the record's
 * components.
 *
 * @param <T> record type
 */
final class RecordTable<T> {

    private final JdbcClient jdbc;
    private final JdbcRepositorySupport.RowReader<T> reader;

    RecordTable(JdbcClient jdbc, JdbcRepositorySupport.RowReader<T> reader) {
        this.jdbc = jdbc;
        this.reader = reader;
    }

    static Map<String, Object> createdUntil(Instant createdNotAfter, int limit) {
        return JdbcRepositorySupport.params("cutoff", JdbcRepositorySupport.toUtc(createdNotAfter), "limit", limit);
    }

    Optional<T> one(String sql, Map<String, Object> params) {
        return JdbcRepositorySupport.queryOptional(jdbc, sql, params, reader);
    }

    List<T> list(String sql, Map<String, Object> params) {
        return JdbcRepositorySupport.queryList(jdbc, sql, params, reader);
    }

    int write(String sql, T record) {
        return jdbc.sql(sql).paramSource(new RecordParameterSource(record)).update();
    }
}
