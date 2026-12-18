package com.example.billing.config;

import com.example.billing.application.GatewayEventRepository;
import com.example.billing.application.GatewayWebhookService;
import com.example.billing.application.OutboxPublisher;
import com.example.billing.application.OutboxRelay;
import com.example.billing.application.OutboxRepository;
import com.example.billing.application.PaymentGateway;
import com.example.billing.application.PaymentLedger;
import com.example.billing.application.PaymentRepository;
import com.example.billing.application.ReconciliationService;
import com.example.billing.application.RefundLedger;
import com.example.billing.application.RefundRepository;
import com.example.billing.application.WebhookBodyParser;
import com.example.billing.application.WebhookLedger;
import com.example.billing.application.WebhookSignatureVerifier;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Wires the gateway webhook, the reconciliation of stuck operations and the outbox relay, and enables the scheduled
 * jobs that run the last two.
 */
@Configuration
@EnableScheduling
public class PaymentOperationsConfiguration {

    private final Clock clock;

    public PaymentOperationsConfiguration(Clock clock) {
        this.clock = clock;
    }

    @Bean
    public WebhookLedger webhookLedger(GatewayEventRepository events, PaymentRepository payments, PaymentLedger ledger) {
        return new WebhookLedger(events, payments, ledger, clock);
    }

    @Bean
    public GatewayWebhookService gatewayWebhookService(
            WebhookSignatureVerifier verifier,
            WebhookBodyParser parser,
            WebhookLedger webhookLedger
    ) {
        return new GatewayWebhookService(verifier, parser, webhookLedger);
    }

    @Bean
    public ReconciliationService reconciliationService(
            PaymentRepository payments,
            RefundRepository refunds,
            PaymentLedger paymentLedger,
            RefundLedger refundLedger,
            PaymentGateway gateway,
            PaymentProperties properties
    ) {
        return new ReconciliationService(payments, refunds, paymentLedger, refundLedger, gateway,
                properties.stuckAfter(), clock);
    }

    @Bean
    public OutboxRelay outboxRelay(OutboxRepository outbox, OutboxPublisher publisher) {
        return new OutboxRelay(outbox, publisher, clock);
    }
}
