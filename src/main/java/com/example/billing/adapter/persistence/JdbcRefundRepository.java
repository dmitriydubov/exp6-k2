package com.example.billing.adapter.persistence;

import com.example.billing.application.RefundRepository;
import com.example.billing.domain.Money;
import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundStatus;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Relational persistence adapter for payment refunds; lists follow the write order {@code seq}.
 */
public class JdbcRefundRepository implements RefundRepository {

    private static final String COLUMNS = "id, payment_id, idempotency_key, amount, status, gateway_refund_id, "
            + "failure_reason, created_at, updated_at";
    private static final String SELECT = "SELECT " + COLUMNS + " FROM refunds";

    private final JdbcClient jdbc;

    public JdbcRefundRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Refund> findById(String id) {
        return JdbcRepositorySupport.queryOptional(jdbc, SELECT + " WHERE id = :id", Map.of("id", id), this::map);
    }

    @Override
    public Optional<Refund> findByIdempotencyKey(String paymentId, String idempotencyKey) {
        String sql = SELECT + " WHERE payment_id = :paymentId AND idempotency_key = :key";
        return JdbcRepositorySupport.queryOptional(jdbc, sql,
                JdbcRepositorySupport.params("paymentId", paymentId, "key", idempotencyKey), this::map);
    }

    @Override
    public List<Refund> findByPayment(String paymentId) {
        String sql = SELECT + " WHERE payment_id = :paymentId ORDER BY seq";
        return JdbcRepositorySupport.queryList(jdbc, sql, Map.of("paymentId", paymentId), this::map);
    }

    @Override
    public List<Refund> findStuck(Instant createdNotAfter, int limit) {
        String sql = SELECT + " WHERE status = 'PENDING' AND created_at <= :cutoff ORDER BY seq LIMIT :limit";
        return JdbcRepositorySupport.queryList(jdbc, sql,
                JdbcRepositorySupport.params("cutoff", JdbcRepositorySupport.toUtc(createdNotAfter), "limit", limit),
                this::map);
    }

    @Override
    public Money sumPending(String paymentId) {
        BigDecimal sum = jdbc.sql("SELECT COALESCE(SUM(amount), 0) FROM refunds "
                        + "WHERE payment_id = :paymentId AND status = 'PENDING'")
                .param("paymentId", paymentId)
                .query(BigDecimal.class)
                .single();
        return Money.ofDecimal(sum);
    }

    @Override
    public void insert(Refund refund) {
        JdbcRepositorySupport.insertRow(jdbc, "refunds", COLUMNS,
                refund.id(),
                refund.paymentId(),
                refund.idempotencyKey(),
                refund.amount().asBigDecimal(),
                refund.status().name(),
                refund.gatewayRefundId(),
                refund.failureReason(),
                JdbcRepositorySupport.toUtc(refund.createdAt()),
                JdbcRepositorySupport.toUtc(refund.updatedAt()));
    }

    @Override
    public boolean transitionPending(Refund resolved) {
        String sql = "UPDATE refunds SET status = :status, gateway_refund_id = :gatewayRefundId, "
                + "failure_reason = :reason, updated_at = :updatedAt WHERE id = :id AND status = 'PENDING'";
        return JdbcRepositorySupport.execute(jdbc, sql, JdbcRepositorySupport.params(
                "status", resolved.status().name(),
                "gatewayRefundId", resolved.gatewayRefundId(),
                "reason", resolved.failureReason(),
                "updatedAt", JdbcRepositorySupport.toUtc(resolved.updatedAt()),
                "id", resolved.id())) == 1;
    }

    private Refund map(ResultSet rs) throws SQLException {
        return new Refund(
                rs.getString("id"),
                rs.getString("payment_id"),
                rs.getString("idempotency_key"),
                Money.ofDecimal(rs.getBigDecimal("amount")),
                RefundStatus.valueOf(rs.getString("status")),
                rs.getString("gateway_refund_id"),
                rs.getString("failure_reason"),
                JdbcRepositorySupport.readInstant(rs, "created_at"),
                JdbcRepositorySupport.readInstant(rs, "updated_at")
        );
    }
}
