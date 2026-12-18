package com.example.billing.application;

import com.example.billing.domain.Account;
import com.example.billing.domain.AuditEvent;
import com.example.billing.domain.Invoice;
import com.example.billing.domain.OutboxEvent;
import com.example.billing.domain.Payment;
import com.example.billing.domain.Refund;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * In-memory payment stand on top of {@link BillingTestFixture}: payment ports, a scripted gateway, a recording pause
 * and the payment services wired as in the application. Clock at 2027-03-10T12:00:00Z.
 */
public final class PaymentTestFixture {

    public static final Instant T0 = Instant.parse("2027-03-10T12:00:00Z");
    public static final String SECRET = "local-dev-secret";

    public final BillingTestFixture billing = new BillingTestFixture();
    public final InMemoryPaymentRepository payments = billing.payments;
    public final InMemoryRefundRepository refunds = new InMemoryRefundRepository();
    public final InMemoryOutboxRepository outbox = new InMemoryOutboxRepository();
    public final InMemoryGatewayEventRepository gatewayEvents = new InMemoryGatewayEventRepository();
    public final ScriptedGateway gateway = new ScriptedGateway();
    public final RecordingPause pause = new RecordingPause();
    public final RecordingOutboxPublisher publisher = new RecordingOutboxPublisher();

    public final OutboxService outboxService = new OutboxService(outbox, billing.ids, billing.clock);
    public final PaymentJournal journal = new PaymentJournal(outboxService, billing.auditService);
    public final GatewayRetrier retrier;
    public final PaymentLedger paymentLedger = new PaymentLedger(billing.invoices, payments, billing.invoiceGuard,
            journal, billing.ids, billing.clock);
    public final PaymentService paymentService;
    public final RefundLedger refundLedger = new RefundLedger(payments, refunds, journal, billing.ids, billing.clock);
    public final RefundService refundService;
    public final PaymentQueryService queries = new PaymentQueryService(payments, refunds, billing.invoiceService);
    public final WebhookLedger webhookLedger = new WebhookLedger(gatewayEvents, payments, paymentLedger, billing.clock);
    public final GatewayWebhookService webhookService = new GatewayWebhookService(
            new WebhookSignatureVerifier(SECRET, Duration.ofMinutes(5), billing.clock),
            new StubWebhookBodyParser(),
            webhookLedger);
    public final ReconciliationService reconciliation = new ReconciliationService(
            new StuckRecordReconciler<>(payments, new PaymentStatusCheck(paymentLedger, gateway, billing.clock)),
            new StuckRecordReconciler<>(refunds, new RefundStatusCheck(refundLedger, gateway)),
            Duration.ofMinutes(15), billing.clock);
    public final OutboxRelay relay = new OutboxRelay(outbox, publisher, billing.clock);

    public PaymentTestFixture() {
        this(new RetryPolicy(3, Duration.ofMillis(200)));
    }

    public PaymentTestFixture(RetryPolicy policy) {
        billing.setNow(T0);
        retrier = new GatewayRetrier(policy, pause);
        paymentService = new PaymentService(paymentLedger, gateway, retrier, billing.clock);
        refundService = new RefundService(refundLedger, gateway, retrier);
    }

    /** Plan PAY_M (60.25 per seat), organization with two seats from 2027-03-01: open invoice of 120.50. */
    public Invoice openInvoice(String externalRef) {
        if (billing.plans.findByCode("PAY_M").isEmpty()) {
            billing.planService.create(new CreatePlanCommand("PAY_M", "Pay monthly", "GROWTH", "MONTHLY",
                    "60.25", 100L, "0.10"));
        }
        Account account = billing.accountService.create(new CreateAccountCommand(externalRef, "Org " + externalRef));
        return billing.subscriptionService.create(
                new CreateSubscriptionCommand(account.id(), "PAY_M", 2, "2027-03-01")).initialInvoice();
    }

    public IdempotentResult<Payment> pay(Invoice invoice, String key) {
        return paymentService.pay(new CreatePaymentCommand(invoice.id(), key));
    }

    public Payment succeededPayment(String externalRef) {
        return pay(openInvoice(externalRef), "pay-1").record();
    }

    public IdempotentResult<Refund> refund(Payment payment, String key, String amount) {
        return refundService.refund(new CreateRefundCommand(payment.id(), key, amount));
    }

    public Invoice invoice(String id) {
        return billing.invoices.findById(id).orElseThrow();
    }

    public Payment payment(String id) {
        return payments.findById(id).orElseThrow();
    }

    public List<OutboxEvent> outboxEvents() {
        return outbox.events();
    }

    public List<String> auditTypes(String entityType, String entityId) {
        return billing.auditEvents.findByEntity(entityType, entityId).stream().map(AuditEvent::eventType).toList();
    }

    public List<AuditEvent> audit(String entityType, String entityId) {
        return billing.auditEvents.findByEntity(entityType, entityId);
    }

    public void setNow(Instant now) {
        billing.setNow(now);
    }
}
