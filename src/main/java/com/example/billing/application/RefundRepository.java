package com.example.billing.application;

import com.example.billing.domain.Money;
import com.example.billing.domain.Refund;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface RefundRepository {

    Optional<Refund> findById(String id);

    Optional<Refund> findByIdempotencyKey(String paymentId, String idempotencyKey);

    List<Refund> findByPayment(String paymentId);

    List<Refund> findStuck(Instant createdNotAfter, int limit);

    Money sumPending(String paymentId);

    void insert(Refund refund);

    boolean transitionPending(Refund resolved);
}
