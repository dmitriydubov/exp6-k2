package com.example.billing.application;

import com.example.billing.domain.Payment;
import java.util.List;
import java.util.Optional;

public interface PaymentRepository extends StuckRecords<Payment> {

    Optional<Payment> findById(String id);

    Optional<Payment> lockById(String id);

    Optional<Payment> findByIdempotencyKey(String invoiceId, String idempotencyKey);

    Optional<Payment> findPendingByInvoice(String invoiceId);

    List<Payment> findByInvoice(String invoiceId);

    void insert(Payment payment);

    boolean transitionPending(Payment resolved);

    void saveRefundTotals(Payment refunded);
}
