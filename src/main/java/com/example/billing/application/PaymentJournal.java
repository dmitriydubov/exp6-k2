package com.example.billing.application;

import com.example.billing.domain.Invoice;
import com.example.billing.domain.Payment;
import com.example.billing.domain.Refund;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Outbox events and audit entries of payment outcomes, written inside the caller's transaction; payloads follow the
 * field order of their contracts.
 */
public class PaymentJournal {

    private static final String ENTITY_PAYMENT = "PAYMENT";
    private static final String ENTITY_INVOICE = "INVOICE";

    private final OutboxService outbox;
    private final AuditService audit;

    public PaymentJournal(OutboxService outbox, AuditService audit) {
        this.outbox = outbox;
        this.audit = audit;
    }

    public void paymentSucceeded(Invoice invoice, Payment payment, Instant paidAt) {
        outbox.append(ENTITY_INVOICE, invoice.id(), "INVOICE_PAID", ordered("invoiceId", invoice.id(),
                "accountId", invoice.accountId(), "subscriptionId", invoice.subscriptionId(), "paymentId", payment.id(),
                "amount", payment.amount().toString(), "paidAt", paidAt.toString()));
        audit.append(ENTITY_PAYMENT, payment.id(), "PAYMENT_SUCCEEDED", "invoiceId=" + payment.invoiceId()
                + ",amount=" + payment.amount() + ",chargeId=" + payment.chargeId());
        audit.append(ENTITY_INVOICE, invoice.id(), "INVOICE_PAID", "total=" + invoice.total());
    }

    public void paymentFailed(Payment payment) {
        outbox.append(ENTITY_PAYMENT, payment.id(), "PAYMENT_FAILED", ordered("paymentId", payment.id(),
                "invoiceId", payment.invoiceId(), "reason", payment.failureReason()));
    }

    public void paymentRefunded(Payment refunded, Refund refund) {
        outbox.append(ENTITY_PAYMENT, refunded.id(), "PAYMENT_REFUNDED", ordered("paymentId", refunded.id(),
                "refundId", refund.id(), "amount", refund.amount().toString(),
                "refundedTotal", refunded.refundedAmount().toString()));
        audit.append(ENTITY_PAYMENT, refunded.id(), "PAYMENT_REFUNDED", "refundId=" + refund.id()
                + ",amount=" + refund.amount() + ",refundedTotal=" + refunded.refundedAmount());
    }

    private static Map<String, String> ordered(String... keyValues) {
        Map<String, String> payload = new LinkedHashMap<>();
        for (int index = 0; index < keyValues.length; index += 2) {
            payload.put(keyValues[index], keyValues[index + 1]);
        }
        return payload;
    }
}
