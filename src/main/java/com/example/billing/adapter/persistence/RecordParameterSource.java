package com.example.billing.adapter.persistence;

import com.example.billing.domain.Money;
import java.time.Instant;
import org.springframework.jdbc.core.namedparam.AbstractSqlParameterSource;
import org.springframework.jdbc.core.namedparam.SimplePropertySqlParameterSource;

/**
 * Named statement parameters taken from the components of a domain record and converted to column types: money as
 * a decimal, moments in UTC, statuses by name.
 */
final class RecordParameterSource extends AbstractSqlParameterSource {

    private final SimplePropertySqlParameterSource components;

    RecordParameterSource(Object record) {
        this.components = new SimplePropertySqlParameterSource(record);
    }

    @Override
    public boolean hasValue(String paramName) {
        return components.hasValue(paramName);
    }

    @Override
    public Object getValue(String paramName) {
        return toColumnValue(components.getValue(paramName));
    }

    private static Object toColumnValue(Object value) {
        return switch (value) {
            case Money money -> money.asBigDecimal();
            case Instant instant -> JdbcRepositorySupport.toUtc(instant);
            case Enum<?> status -> status.name();
            case null, default -> value;
        };
    }
}
