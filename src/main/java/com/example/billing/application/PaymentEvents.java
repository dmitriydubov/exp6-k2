package com.example.billing.application;

import com.example.billing.domain.Invoice;
import com.example.billing.domain.Payment;
import com.example.billing.domain.Refund;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Payloads of payment outbox events and audit entries in the order of their contracts.
 */
public final class PaymentEvents {

    private PaymentEvents() {
    }

    public static Map<String, String> invoicePaid(Invoice invoice, Payment payment, Instant paidAt) {
        return ordered("invoiceId", invoice.id(), "accountId", invoice.accountId(),
                "subscriptionId", invoice.subscriptionId(), "paymentId", payment.id(),
                "amount", payment.amount().toString(), "paidAt", paidAt.toString());
    }

    public static Map<String, String> paymentFailed(Payment payment) {
        return ordered("paymentId", payment.id(), "invoiceId", payment.invoiceId(), "reason", payment.failureReason());
    }

    public static Map<String, String> paymentRefunded(Payment payment, Refund refund) {
        return ordered("paymentId", payment.id(), "refundId", refund.id(), "amount", refund.amount().toString(),
                "refundedTotal", payment.refundedAmount().toString());
    }

    public static String succeededAudit(Payment payment) {
        return "invoiceId=" + payment.invoiceId() + ",amount=" + payment.amount() + ",chargeId=" + payment.chargeId();
    }

    public static String refundedAudit(Payment payment, Refund refund) {
        return "refundId=" + refund.id() + ",amount=" + refund.amount() + ",refundedTotal=" + payment.refundedAmount();
    }

    private static Map<String, String> ordered(String... keyValues) {
        Map<String, String> payload = new LinkedHashMap<>();
        for (int index = 0; index < keyValues.length; index += 2) {
            payload.put(keyValues[index], keyValues[index + 1]);
        }
        return payload;
    }
}
