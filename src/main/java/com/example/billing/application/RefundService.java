package com.example.billing.application;

import com.example.billing.domain.Money;
import com.example.billing.domain.Refund;
import java.util.List;

/**
 * Refunds payments through the gateway: records the refund as pending, calls the gateway outside any transaction
 * with repeats and records the outcome; reads refunds of a payment.
 */
public class RefundService {

    private final RefundLedger ledger;
    private final PaymentRepository payments;
    private final RefundRepository refunds;
    private final PaymentGateway gateway;
    private final GatewayRetrier retrier;

    public RefundService(
            RefundLedger ledger,
            PaymentRepository payments,
            RefundRepository refunds,
            PaymentGateway gateway,
            GatewayRetrier retrier
    ) {
        this.ledger = ledger;
        this.payments = payments;
        this.refunds = refunds;
        this.gateway = gateway;
        this.retrier = retrier;
    }

    public IdempotentResult<Refund> refund(CreateRefundCommand cmd) {
        String paymentId = InputValidator.requireKey(cmd.paymentId(), "paymentId");
        String key = InputValidator.requireKey(cmd.idempotencyKey(), "idempotencyKey");
        Money amount = AmountValidator.requirePositiveAmount(cmd.amount(), "amount");
        RefundOpening opening = ledger.open(paymentId, key, amount);
        if (opening.replayed()) {
            return new IdempotentResult<>(opening.refund(), true);
        }
        return new IdempotentResult<>(execute(opening), false);
    }

    public List<Refund> listByPayment(String rawPaymentId) {
        String id = InputValidator.requireKey(rawPaymentId, "paymentId");
        if (payments.findById(id).isEmpty()) {
            throw BillingException.notFound(id);
        }
        return refunds.findByPayment(id);
    }

    private Refund execute(RefundOpening opening) {
        Refund pending = opening.refund();
        Attempted<RefundReceipt> attempted = retrier.call(() -> gateway.refund(pending, opening.chargeId()));
        return RefundResolutions.ofRefund(attempted.reply())
                .map(resolution -> ledger.settle(pending, resolution).record())
                .orElse(pending);
    }
}
