package com.example.billing.application;

import com.example.billing.domain.Payment;
import java.time.Clock;
import java.util.OptionalInt;

/**
 * Pays invoices through the gateway: records the payment as pending, calls the gateway outside any transaction with
 * repeats and records the outcome.
 */
public class PaymentService {

    private final PaymentLedger ledger;
    private final PaymentGateway gateway;
    private final GatewayRetrier retrier;
    private final Clock clock;

    public PaymentService(PaymentLedger ledger, PaymentGateway gateway, GatewayRetrier retrier, Clock clock) {
        this.ledger = ledger;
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

    private Payment charge(Payment pending) {
        Attempted<ChargeReceipt> attempted = retrier.call(() -> gateway.charge(pending));
        PaymentSettlement settlement = new PaymentSettlement(ChargeResolutions.of(attempted.reply()),
                OptionalInt.of(attempted.attempts()), clock.instant());
        return ledger.settle(pending, settlement).record();
    }
}
