package com.example.billing.adapter.web;

import com.example.billing.application.IdempotentResult;
import com.example.billing.application.ReconciliationReport;
import com.example.billing.application.WebhookReceipt;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundStatus;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * Maps payments, refunds, reconciliation counters and webhook receipts to HTTP views. A new payment or refund
 * answers {@code 202} while it is pending and {@code 201} otherwise; a repeat answers {@code 200}.
 */
public final class PaymentViewMapper {

    private PaymentViewMapper() {
    }

    public static ResponseEntity<PaymentView> toPaymentResponse(IdempotentResult<Payment> result) {
        HttpStatus written = result.record().status() == PaymentStatus.PENDING ? HttpStatus.ACCEPTED : HttpStatus.CREATED;
        return ResponseEntity.status(result.replayed() ? HttpStatus.OK : written)
                .body(toPaymentView(result.record(), result.replayed()));
    }

    public static ResponseEntity<RefundView> toRefundResponse(IdempotentResult<Refund> result) {
        HttpStatus written = result.record().status() == RefundStatus.PENDING ? HttpStatus.ACCEPTED : HttpStatus.CREATED;
        return ResponseEntity.status(result.replayed() ? HttpStatus.OK : written)
                .body(toRefundView(result.record(), result.replayed()));
    }

    public static PaymentView toPaymentView(Payment payment, boolean replayed) {
        return new PaymentView(
                payment.id(),
                payment.invoiceId(),
                payment.accountId(),
                payment.amount().toString(),
                payment.refundedAmount().toString(),
                payment.status().name(),
                payment.chargeId(),
                payment.failureReason(),
                payment.attempts(),
                payment.createdAt().toString(),
                payment.updatedAt().toString(),
                replayed
        );
    }

    public static RefundView toRefundView(Refund refund, boolean replayed) {
        return new RefundView(
                refund.id(),
                refund.paymentId(),
                refund.amount().toString(),
                refund.status().name(),
                refund.gatewayRefundId(),
                refund.failureReason(),
                refund.createdAt().toString(),
                refund.updatedAt().toString(),
                replayed
        );
    }

    public static List<PaymentView> toPaymentViews(List<Payment> payments) {
        return payments.stream().map(payment -> toPaymentView(payment, false)).toList();
    }

    public static List<RefundView> toRefundViews(List<Refund> refunds) {
        return refunds.stream().map(refund -> toRefundView(refund, false)).toList();
    }

    public static ReconciliationView toReconciliationView(ReconciliationReport report) {
        return new ReconciliationView(report.checked(), report.succeeded(), report.failed(), report.stillPending());
    }

    public static WebhookReceiptView toWebhookView(WebhookReceipt receipt) {
        return new WebhookReceiptView(receipt.eventId(), receipt.outcome().name());
    }
}
