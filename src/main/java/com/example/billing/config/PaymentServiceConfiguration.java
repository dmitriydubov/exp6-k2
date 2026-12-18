package com.example.billing.config;

import com.example.billing.application.AuditService;
import com.example.billing.application.GatewayRetrier;
import com.example.billing.application.IdGenerator;
import com.example.billing.application.InvoiceRepository;
import com.example.billing.application.OpenInvoiceGuard;
import com.example.billing.application.OutboxRepository;
import com.example.billing.application.OutboxService;
import com.example.billing.application.PaymentGateway;
import com.example.billing.application.PaymentLedger;
import com.example.billing.application.PaymentRepository;
import com.example.billing.application.PaymentService;
import com.example.billing.application.RefundLedger;
import com.example.billing.application.RefundRepository;
import com.example.billing.application.RefundService;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires payment and refund services and their transactional write steps; the steps are separate beans so that their
 * transactions open through the proxy.
 */
@Configuration
public class PaymentServiceConfiguration {

    private final PaymentRepository payments;
    private final RefundRepository refunds;
    private final IdGenerator ids;
    private final Clock clock;

    public PaymentServiceConfiguration(PaymentRepository payments, RefundRepository refunds, IdGenerator ids, Clock clock) {
        this.payments = payments;
        this.refunds = refunds;
        this.ids = ids;
        this.clock = clock;
    }

    @Bean
    public OpenInvoiceGuard openInvoiceGuard() {
        return new OpenInvoiceGuard(payments);
    }

    @Bean
    public OutboxService outboxService(OutboxRepository outbox) {
        return new OutboxService(outbox, ids, clock);
    }

    @Bean
    public PaymentLedger paymentLedger(
            InvoiceRepository invoices,
            OpenInvoiceGuard openInvoiceGuard,
            OutboxService outboxService,
            AuditService auditService
    ) {
        return new PaymentLedger(invoices, payments, openInvoiceGuard, outboxService, auditService, ids, clock);
    }

    @Bean
    public PaymentService paymentService(
            PaymentLedger paymentLedger,
            InvoiceRepository invoices,
            PaymentGateway gateway,
            GatewayRetrier gatewayRetrier
    ) {
        return new PaymentService(paymentLedger, payments, invoices, gateway, gatewayRetrier, clock);
    }

    @Bean
    public RefundLedger refundLedger(OutboxService outboxService, AuditService auditService) {
        return new RefundLedger(payments, refunds, outboxService, auditService, ids, clock);
    }

    @Bean
    public RefundService refundService(RefundLedger refundLedger, PaymentGateway gateway, GatewayRetrier gatewayRetrier) {
        return new RefundService(refundLedger, payments, refunds, gateway, gatewayRetrier);
    }
}
