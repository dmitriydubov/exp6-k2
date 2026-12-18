package com.example.billing.application;

import com.example.billing.domain.Money;
import com.example.billing.domain.Refund;

/**
 * Refunds payments through the gateway: records the refund as pending, calls the gateway outside any transaction
 * with repeats and records the outcome.
 */
public class RefundService {

    private final RefundLedger ledger;
    private final PaymentGateway gateway;
    private final GatewayRetrier retrier;

    public RefundService(RefundLedger ledger, PaymentGateway gateway, GatewayRetrier retrier) {
        this.ledger = ledger;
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

    private Refund execute(RefundOpening opening) {
        Refund pending = opening.refund();
        Attempted<RefundReceipt> attempted = retrier.call(() -> gateway.refund(pending, opening.chargeId()));
        return RefundResolutions.of(attempted.reply())
                .map(resolution -> ledger.settle(pending, resolution).record())
                .orElse(pending);
    }
}
