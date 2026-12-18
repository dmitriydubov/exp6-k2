package com.example.billing.application;

import com.example.billing.domain.Invoice;
import com.example.billing.domain.InvoiceStatus;

/**
 * Admits a change of a locked invoice only while it is open and has no payment in progress.
 */
public class OpenInvoiceGuard {

    private final PaymentRepository payments;

    public OpenInvoiceGuard(PaymentRepository payments) {
        this.payments = payments;
    }

    public void requireOpenWithoutPayment(Invoice invoice) {
        if (invoice.status() != InvoiceStatus.OPEN) {
            throw BillingException.unprocessable("INVOICE_NOT_OPEN", invoice.status().name());
        }
        payments.findPendingByInvoice(invoice.id()).ifPresent(pending -> {
            throw BillingException.conflict("PAYMENT_IN_PROGRESS", pending.id());
        });
    }
}
