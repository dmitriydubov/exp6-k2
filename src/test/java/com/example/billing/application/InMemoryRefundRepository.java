package com.example.billing.application;

import com.example.billing.domain.Money;
import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundStatus;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * Refunds in insertion order with the conditional transition of the relational adapter.
 */
public final class InMemoryRefundRepository implements RefundRepository {

    private final List<Refund> rows = new ArrayList<>();
    private UnaryOperator<Refund> closedByAnotherPath;

    @Override
    public Optional<Refund> findById(String id) {
        return rows.stream().filter(r -> r.id().equals(id)).findAny();
    }

    @Override
    public Optional<Refund> findByIdempotencyKey(String paymentId, String idempotencyKey) {
        return rows.stream()
                .filter(r -> r.paymentId().equals(paymentId) && r.idempotencyKey().equals(idempotencyKey))
                .findAny();
    }

    @Override
    public List<Refund> findByPayment(String paymentId) {
        return rows.stream().filter(r -> r.paymentId().equals(paymentId)).toList();
    }

    @Override
    public List<Refund> findStuck(Instant createdNotAfter, int limit) {
        return rows.stream()
                .filter(r -> r.status() == RefundStatus.PENDING && !r.createdAt().isAfter(createdNotAfter))
                .limit(limit)
                .toList();
    }

    @Override
    public Money sumPending(String paymentId) {
        return rows.stream()
                .filter(r -> r.paymentId().equals(paymentId) && r.status() == RefundStatus.PENDING)
                .map(Refund::amount)
                .reduce(Money.ZERO, Money::add);
    }

    @Override
    public void insert(Refund refund) {
        rows.add(refund);
    }

    @Override
    public boolean transitionPending(Refund resolved) {
        if (closedByAnotherPath != null) {
            replace(closedByAnotherPath.apply(findById(resolved.id()).orElseThrow()));
            closedByAnotherPath = null;
            return false;
        }
        boolean pending = findById(resolved.id()).orElseThrow().status() == RefundStatus.PENDING;
        if (pending) {
            replace(resolved);
        }
        return pending;
    }

    /** The next conditional transition finds the refund already closed by another path into the given state. */
    public void closeOnNextTransition(UnaryOperator<Refund> closer) {
        this.closedByAnotherPath = closer;
    }

    public void replace(Refund refund) {
        rows.replaceAll(r -> r.id().equals(refund.id()) ? refund : r);
    }

    public List<Refund> all() {
        return List.copyOf(rows);
    }
}
