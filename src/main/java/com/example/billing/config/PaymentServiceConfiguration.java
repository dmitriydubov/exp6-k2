package com.example.billing.config;

import com.example.billing.application.AuditService;
import com.example.billing.application.GatewayRetrier;
import com.example.billing.application.IdGenerator;
import com.example.billing.application.InvoiceRepository;
import com.example.billing.application.InvoiceService;
import com.example.billing.application.OpenInvoiceGuard;
import com.example.billing.application.OutboxRepository;
import com.example.billing.application.OutboxService;
import com.example.billing.application.PaymentGateway;
import com.example.billing.application.PaymentJournal;
import com.example.billing.application.PaymentLedger;
import com.example.billing.application.PaymentQueryService;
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
    public PaymentJournal paymentJournal(OutboxRepository outbox, AuditService auditService) {
        return new PaymentJournal(new OutboxService(outbox, ids, clock), auditService);
    }

    @Bean
    public PaymentLedger paymentLedger(InvoiceRepository invoices, OpenInvoiceGuard guard, PaymentJournal journal) {
        return new PaymentLedger(invoices, payments, guard, journal, ids, clock);
    }

    @Bean
    public PaymentService paymentService(PaymentLedger ledger, PaymentGateway gateway, GatewayRetrier retrier) {
        return new PaymentService(ledger, gateway, retrier, clock);
    }

    @Bean
    public RefundLedger refundLedger(PaymentJournal journal) {
        return new RefundLedger(payments, refunds, journal, ids, clock);
    }

    @Bean
    public RefundService refundService(RefundLedger ledger, PaymentGateway gateway, GatewayRetrier retrier) {
        return new RefundService(ledger, gateway, retrier);
    }

    @Bean
    public PaymentQueryService paymentQueryService(InvoiceService invoiceService) {
        return new PaymentQueryService(payments, refunds, invoiceService);
    }
}
