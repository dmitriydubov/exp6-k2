package com.example.billing.application;

import com.example.billing.domain.Payment;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface PaymentRepository {

    Optional<Payment> findById(String id);

    Optional<Payment> lockById(String id);

    Optional<Payment> findByIdempotencyKey(String invoiceId, String idempotencyKey);

    Optional<Payment> findPendingByInvoice(String invoiceId);

    List<Payment> findByInvoice(String invoiceId);

    List<Payment> findStuck(Instant createdNotAfter, int limit);

    void insert(Payment payment);

    boolean transitionPending(Payment resolved);

    void saveRefundTotals(Payment refunded);
}
