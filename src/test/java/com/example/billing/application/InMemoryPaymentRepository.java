package com.example.billing.application;

import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * Payments in insertion order with the conditional transition of the relational adapter.
 */
public final class InMemoryPaymentRepository implements PaymentRepository {

    private final List<Payment> rows = new ArrayList<>();
    private UnaryOperator<Payment> closedByAnotherPath;

    @Override
    public Optional<Payment> findById(String id) {
        return rows.stream().filter(p -> p.id().equals(id)).findAny();
    }

    @Override
    public Optional<Payment> lockById(String id) {
        return findById(id);
    }

    @Override
    public Optional<Payment> findByIdempotencyKey(String invoiceId, String idempotencyKey) {
        return rows.stream()
                .filter(p -> p.invoiceId().equals(invoiceId) && p.idempotencyKey().equals(idempotencyKey))
                .findAny();
    }

    @Override
    public Optional<Payment> findPendingByInvoice(String invoiceId) {
        return rows.stream()
                .filter(p -> p.invoiceId().equals(invoiceId) && p.status() == PaymentStatus.PENDING)
                .findAny();
    }

    @Override
    public List<Payment> findByInvoice(String invoiceId) {
        return rows.stream().filter(p -> p.invoiceId().equals(invoiceId)).toList();
    }

    @Override
    public List<Payment> findStuck(Instant createdNotAfter, int limit) {
        return rows.stream()
                .filter(p -> p.status() == PaymentStatus.PENDING && !p.createdAt().isAfter(createdNotAfter))
                .limit(limit)
                .toList();
    }

    @Override
    public void insert(Payment payment) {
        rows.add(payment);
    }

    @Override
    public boolean transitionPending(Payment resolved) {
        if (closedByAnotherPath != null) {
            replace(closedByAnotherPath.apply(findById(resolved.id()).orElseThrow()));
            closedByAnotherPath = null;
            return false;
        }
        boolean pending = findById(resolved.id()).orElseThrow().status() == PaymentStatus.PENDING;
        if (pending) {
            replace(resolved);
        }
        return pending;
    }

    @Override
    public void saveRefundTotals(Payment refunded) {
        replace(refunded);
    }

    /** The next conditional transition finds the payment already closed by another path into the given state. */
    public void closeOnNextTransition(UnaryOperator<Payment> closer) {
        this.closedByAnotherPath = closer;
    }

    public void replace(Payment payment) {
        rows.replaceAll(p -> p.id().equals(payment.id()) ? payment : p);
    }

    public List<Payment> all() {
        return List.copyOf(rows);
    }
}
