package com.example.billing.application;

import com.example.billing.domain.Invoice;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentLifecycle;
import com.example.billing.domain.PaymentStatus;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import org.springframework.transaction.annotation.Transactional;

/**
 * Transactional write steps of a payment: recording it as pending and recording its outcome together with the
 * invoice, outbox and audit changes. Each step starts by locking the invoice row.
 */
public class PaymentLedger {

    private final InvoiceRepository invoices;
    private final PaymentRepository payments;
    private final OpenInvoiceGuard guard;
    private final PaymentJournal journal;
    private final IdGenerator ids;
    private final Clock clock;

    public PaymentLedger(
            InvoiceRepository invoices,
            PaymentRepository payments,
            OpenInvoiceGuard guard,
            PaymentJournal journal,
            IdGenerator ids,
            Clock clock
    ) {
        this.invoices = invoices;
        this.payments = payments;
        this.guard = guard;
        this.journal = journal;
        this.ids = ids;
        this.clock = clock;
    }

    @Transactional
    public IdempotentResult<Payment> open(String invoiceId, String idempotencyKey) {
        Invoice invoice = invoices.lockById(invoiceId).orElseThrow(() -> BillingException.notFound(invoiceId));
        Optional<Payment> existing = payments.findByIdempotencyKey(invoiceId, idempotencyKey);
        if (existing.isPresent()) {
            return new IdempotentResult<>(existing.get(), true);
        }
        guard.requireOpenWithoutPayment(invoice);
        Payment pending = PaymentLifecycle.open(ids.nextId(), invoice, idempotencyKey, clock.instant());
        payments.insert(pending);
        return new IdempotentResult<>(pending, false);
    }

    @Transactional
    public SettlementResult<Payment> settle(Payment snapshot, PaymentSettlement settlement) {
        Invoice invoice = invoices.lockById(snapshot.invoiceId()).orElseThrow();
        Payment current = payments.findById(snapshot.id()).orElseThrow();
        int attempts = settlement.attempts().orElse(current.attempts());
        Payment resolved = PaymentLifecycle.resolve(current, settlement.resolution(), attempts, clock.instant());
        if (!payments.transitionPending(resolved)) {
            return new SettlementResult<>(payments.findById(snapshot.id()).orElseThrow(), false);
        }
        recordOutcome(invoice, resolved, settlement.paidAt());
        return new SettlementResult<>(resolved, true);
    }

    private void recordOutcome(Invoice invoice, Payment resolved, Instant paidAt) {
        if (resolved.status() == PaymentStatus.SUCCEEDED) {
            markInvoicePaid(invoice, resolved, paidAt);
            journal.paymentSucceeded(invoice, resolved, paidAt);
        }
        if (resolved.status() == PaymentStatus.FAILED) {
            journal.paymentFailed(resolved);
        }
    }

    private void markInvoicePaid(Invoice invoice, Payment payment, Instant paidAt) {
        if (!invoices.markPaid(invoice.id(), paidAt)) {
            throw new IllegalStateException("Invoice " + invoice.id() + " is not open for payment " + payment.id());
        }
    }
}
