package com.example.billing.adapter.persistence;

import com.example.billing.application.PaymentRepository;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Relational persistence adapter for gateway payments; lists follow the write order {@code seq}.
 */
@Repository
public class JdbcPaymentRepository implements PaymentRepository {

    private static final String SELECT = "SELECT id, invoice_id, account_id, idempotency_key, amount, refunded_amount, "
            + "status, charge_id, failure_reason, attempts, created_at, updated_at FROM payments";
    private static final String INSERT = "INSERT INTO payments (id, invoice_id, account_id, idempotency_key, amount, "
            + "refunded_amount, status, charge_id, failure_reason, attempts, created_at, updated_at) VALUES (:id, "
            + ":invoiceId, :accountId, :idempotencyKey, :amount, :refundedAmount, :status, :chargeId, :failureReason, "
            + ":attempts, :createdAt, :updatedAt)";
    private static final String RESOLVE = "UPDATE payments SET status = :status, charge_id = :chargeId, "
            + "failure_reason = :failureReason, attempts = :attempts, updated_at = :updatedAt "
            + "WHERE id = :id AND status = 'PENDING'";
    private static final String REFUND_TOTALS = "UPDATE payments SET refunded_amount = :refundedAmount, "
            + "status = :status, updated_at = :updatedAt WHERE id = :id";
    private static final String BY_ID = SELECT + " WHERE id = :id";
    private static final String BY_KEY = SELECT + " WHERE invoice_id = :invoiceId AND idempotency_key = :key";
    private static final String PENDING_OF_INVOICE = SELECT
            + " WHERE invoice_id = :invoiceId AND status = 'PENDING' ORDER BY seq LIMIT 1";
    private static final String OF_INVOICE = SELECT + " WHERE invoice_id = :invoiceId ORDER BY seq";
    private static final String STUCK = SELECT
            + " WHERE status = 'PENDING' AND created_at <= :cutoff ORDER BY seq LIMIT :limit";

    private final RecordTable<Payment> table;

    public JdbcPaymentRepository(JdbcClient jdbc) {
        this.table = new RecordTable<>(jdbc, JdbcPaymentRepository::map);
    }

    @Override
    public Optional<Payment> findById(String id) {
        return table.one(BY_ID, Map.of("id", id));
    }

    @Override
    public Optional<Payment> lockById(String id) {
        return table.one(BY_ID + " FOR UPDATE", Map.of("id", id));
    }

    @Override
    public Optional<Payment> findByIdempotencyKey(String invoiceId, String idempotencyKey) {
        return table.one(BY_KEY, JdbcRepositorySupport.params("invoiceId", invoiceId, "key", idempotencyKey));
    }

    @Override
    public Optional<Payment> findPendingByInvoice(String invoiceId) {
        return table.one(PENDING_OF_INVOICE, Map.of("invoiceId", invoiceId));
    }

    @Override
    public List<Payment> findByInvoice(String invoiceId) {
        return table.list(OF_INVOICE, Map.of("invoiceId", invoiceId));
    }

    @Override
    public List<Payment> findStuck(Instant createdNotAfter, int limit) {
        return table.list(STUCK, RecordTable.createdUntil(createdNotAfter, limit));
    }

    @Override
    public void insert(Payment payment) {
        table.write(INSERT, payment);
    }

    @Override
    public boolean transitionPending(Payment resolved) {
        return table.write(RESOLVE, resolved) == 1;
    }

    @Override
    public void saveRefundTotals(Payment refunded) {
        table.write(REFUND_TOTALS, refunded);
    }

    private static Payment map(ResultSet rs) throws SQLException {
        return new Payment(
                rs.getString("id"),
                rs.getString("invoice_id"),
                rs.getString("account_id"),
                rs.getString("idempotency_key"),
                JdbcRepositorySupport.readMoney(rs, "amount"),
                JdbcRepositorySupport.readMoney(rs, "refunded_amount"),
                PaymentStatus.valueOf(rs.getString("status")),
                rs.getString("charge_id"),
                rs.getString("failure_reason"),
                rs.getInt("attempts"),
                JdbcRepositorySupport.readInstant(rs, "created_at"),
                JdbcRepositorySupport.readInstant(rs, "updated_at")
        );
    }
}
