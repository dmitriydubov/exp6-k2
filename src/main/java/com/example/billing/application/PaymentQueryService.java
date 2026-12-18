package com.example.billing.application;

import com.example.billing.domain.Payment;
import com.example.billing.domain.Refund;
import java.util.List;

/**
 * Reads payments and refunds in write order.
 */
public class PaymentQueryService {

    private final PaymentRepository payments;
    private final RefundRepository refunds;
    private final InvoiceService invoices;

    public PaymentQueryService(PaymentRepository payments, RefundRepository refunds, InvoiceService invoices) {
        this.payments = payments;
        this.refunds = refunds;
        this.invoices = invoices;
    }

    public Payment getPayment(String rawPaymentId) {
        String id = InputValidator.requireKey(rawPaymentId, "paymentId");
        return payments.findById(id).orElseThrow(() -> BillingException.notFound(id));
    }

    public List<Payment> listByInvoice(String rawInvoiceId) {
        return payments.findByInvoice(invoices.getById(rawInvoiceId).id());
    }

    public List<Refund> listRefunds(String rawPaymentId) {
        return refunds.findByPayment(getPayment(rawPaymentId).id());
    }
}
