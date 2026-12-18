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
import org.springframework.stereotype.Repository;

/**
 * Relational persistence adapter for payment refunds; lists follow the write order {@code seq}.
 */
@Repository
public class JdbcRefundRepository implements RefundRepository {

    private static final String SELECT = "SELECT id, payment_id, idempotency_key, amount, status, gateway_refund_id, "
            + "failure_reason, created_at, updated_at FROM refunds";
    private static final String INSERT = "INSERT INTO refunds (id, payment_id, idempotency_key, amount, status, "
            + "gateway_refund_id, failure_reason, created_at, updated_at) VALUES (:id, :paymentId, :idempotencyKey, "
            + ":amount, :status, :gatewayRefundId, :failureReason, :createdAt, :updatedAt)";
    private static final String BY_ID = SELECT + " WHERE id = :id";
    private static final String BY_KEY = SELECT + " WHERE payment_id = :paymentId AND idempotency_key = :key";
    private static final String OF_PAYMENT = SELECT + " WHERE payment_id = :paymentId ORDER BY seq";
    private static final String STUCK = SELECT
            + " WHERE status = 'PENDING' AND created_at <= :cutoff ORDER BY seq LIMIT :limit";
    private static final String RESOLVE = "UPDATE refunds SET status = :status, gateway_refund_id = :gatewayRefundId, "
            + "failure_reason = :failureReason, updated_at = :updatedAt WHERE id = :id AND status = 'PENDING'";

    private final JdbcClient jdbc;
    private final RecordTable<Refund> table;

    public JdbcRefundRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
        this.table = new RecordTable<>(jdbc, JdbcRefundRepository::map);
    }

    @Override
    public Optional<Refund> findById(String id) {
        return table.one(BY_ID, Map.of("id", id));
    }

    @Override
    public Optional<Refund> findByIdempotencyKey(String paymentId, String idempotencyKey) {
        return table.one(BY_KEY, JdbcRepositorySupport.params("paymentId", paymentId, "key", idempotencyKey));
    }

    @Override
    public List<Refund> findStuck(Instant createdNotAfter, int limit) {
        return table.list(STUCK, RecordTable.createdUntil(createdNotAfter, limit));
    }

    @Override
    public List<Refund> findByPayment(String paymentId) {
        return table.list(OF_PAYMENT, Map.of("paymentId", paymentId));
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
        table.write(INSERT, refund);
    }

    @Override
    public boolean transitionPending(Refund resolved) {
        return table.write(RESOLVE, resolved) == 1;
    }

    private static Refund map(ResultSet rs) throws SQLException {
        return new Refund(
                rs.getString("id"),
                rs.getString("payment_id"),
                rs.getString("idempotency_key"),
                JdbcRepositorySupport.readMoney(rs, "amount"),
                RefundStatus.valueOf(rs.getString("status")),
                rs.getString("gateway_refund_id"),
                rs.getString("failure_reason"),
                JdbcRepositorySupport.readInstant(rs, "created_at"),
                JdbcRepositorySupport.readInstant(rs, "updated_at")
        );
    }
}
