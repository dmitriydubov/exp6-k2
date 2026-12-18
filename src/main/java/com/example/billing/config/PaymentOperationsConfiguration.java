package com.example.billing.config;

import com.example.billing.adapter.outbox.LoggingOutboxPublisher;
import com.example.billing.application.OutboxRelay;
import com.example.billing.application.OutboxRepository;
import com.example.billing.application.PaymentGateway;
import com.example.billing.application.PaymentLedger;
import com.example.billing.application.PaymentRepository;
import com.example.billing.application.PaymentStatusCheck;
import com.example.billing.application.ReconciliationService;
import com.example.billing.application.RefundLedger;
import com.example.billing.application.RefundRepository;
import com.example.billing.application.RefundStatusCheck;
import com.example.billing.application.StuckRecordReconciler;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Wires the reconciliation of stuck payments and refunds and the outbox relay, and enables the scheduled jobs that run
 * them.
 */
@Configuration
@EnableScheduling
public class PaymentOperationsConfiguration {

    private final PaymentGateway gateway;
    private final PaymentProperties properties;
    private final Clock clock;

    public PaymentOperationsConfiguration(PaymentGateway gateway, PaymentProperties properties, Clock clock) {
        this.gateway = gateway;
        this.properties = properties;
        this.clock = clock;
    }

    @Bean
    public ReconciliationService reconciliationService(
            PaymentRepository payments,
            RefundRepository refunds,
            PaymentLedger paymentLedger,
            RefundLedger refundLedger
    ) {
        return new ReconciliationService(
                new StuckRecordReconciler<>(payments, new PaymentStatusCheck(paymentLedger, gateway, clock)),
                new StuckRecordReconciler<>(refunds, new RefundStatusCheck(refundLedger, gateway)),
                properties.stuckAfter(),
                clock);
    }

    @Bean
    public OutboxRelay outboxRelay(OutboxRepository outbox) {
        return new OutboxRelay(outbox, new LoggingOutboxPublisher(), clock);
    }
}
