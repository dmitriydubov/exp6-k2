package com.example.billing.application;

import com.example.billing.domain.Payment;
import java.time.Clock;
import java.util.List;
import java.util.OptionalInt;

/**
 * Pays invoices through the gateway: records the payment as pending, calls the gateway outside any transaction with
 * repeats and records the outcome; reads payments.
 */
public class PaymentService {

    private final PaymentLedger ledger;
    private final PaymentRepository payments;
    private final InvoiceRepository invoices;
    private final PaymentGateway gateway;
    private final GatewayRetrier retrier;
    private final Clock clock;

    public PaymentService(
            PaymentLedger ledger,
            PaymentRepository payments,
            InvoiceRepository invoices,
            PaymentGateway gateway,
            GatewayRetrier retrier,
            Clock clock
    ) {
        this.ledger = ledger;
        this.payments = payments;
        this.invoices = invoices;
        this.gateway = gateway;
        this.retrier = retrier;
        this.clock = clock;
    }

    public IdempotentResult<Payment> pay(CreatePaymentCommand cmd) {
        String invoiceId = InputValidator.requireKey(cmd.invoiceId(), "invoiceId");
        String key = InputValidator.requireKey(cmd.idempotencyKey(), "idempotencyKey");
        IdempotentResult<Payment> opened = ledger.open(invoiceId, key);
        if (opened.replayed()) {
            return opened;
        }
        return new IdempotentResult<>(charge(opened.record()), false);
    }

    public Payment getById(String rawPaymentId) {
        String id = InputValidator.requireKey(rawPaymentId, "paymentId");
        return payments.findById(id).orElseThrow(() -> BillingException.notFound(id));
    }

    public List<Payment> listByInvoice(String rawInvoiceId) {
        String id = InputValidator.requireKey(rawInvoiceId, "invoiceId");
        if (invoices.findById(id).isEmpty()) {
            throw BillingException.notFound(id);
        }
        return payments.findByInvoice(id);
    }

    private Payment charge(Payment pending) {
        Attempted<ChargeReceipt> attempted = retrier.call(() -> gateway.charge(pending));
        PaymentSettlement settlement = new PaymentSettlement(ChargeResolutions.ofCharge(attempted.reply()),
                OptionalInt.of(attempted.attempts()), clock.instant());
        return ledger.settle(pending, settlement).record();
    }
}
