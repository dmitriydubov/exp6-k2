package com.example.billing.application;

import com.example.billing.domain.Payment;
import java.time.Clock;
import java.util.OptionalInt;
import org.springframework.transaction.annotation.Transactional;

/**
 * Applies an accepted webhook event in one transaction: the event is stored first, so a repeated or parallel delivery
 * of the same {@code eventId} changes nothing.
 */
public class WebhookLedger {

    private final GatewayEventRepository events;
    private final PaymentRepository payments;
    private final PaymentLedger paymentLedger;
    private final Clock clock;

    public WebhookLedger(
            GatewayEventRepository events,
            PaymentRepository payments,
            PaymentLedger paymentLedger,
            Clock clock
    ) {
        this.events = events;
        this.payments = payments;
        this.paymentLedger = paymentLedger;
        this.clock = clock;
    }

    @Transactional
    public WebhookOutcome apply(ChargeEvent event) {
        if (!events.insertIfAbsent(event, clock.instant())) {
            return WebhookOutcome.DUPLICATE;
        }
        return payments.findById(event.merchantReference())
                .map(payment -> settle(payment, event))
                .orElse(WebhookOutcome.UNKNOWN_PAYMENT);
    }

    private WebhookOutcome settle(Payment payment, ChargeEvent event) {
        PaymentSettlement settlement = new PaymentSettlement(ChargeResolutions.ofEvent(event), OptionalInt.empty(),
                event.occurredAt());
        boolean applied = paymentLedger.settle(payment, settlement).applied();
        return applied ? WebhookOutcome.APPLIED : WebhookOutcome.ALREADY_FINAL;
    }
}
