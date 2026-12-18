package com.example.billing.application;

import static com.example.billing.application.PaymentTestFixture.T0;
import static com.example.billing.application.WebhookSigner.T0_SECONDS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.domain.Invoice;
import com.example.billing.domain.InvoiceStatus;
import com.example.billing.domain.OutboxEvent;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("risk-replay")
@Tag("risk-atomicity")
@Tag("risk-state")
class GatewayWebhookServiceTest {

    private static String body(String eventId, String type, String chargeId, String reference, String declineCode) {
        return "eventId=" + eventId + "&type=" + type + "&chargeId=" + chargeId + "&merchantReference=" + reference
                + "&occurredAt=2027-03-10T11:59:00Z" + (declineCode == null ? "" : "&declineCode=" + declineCode);
    }

    private static WebhookReceipt deliver(PaymentTestFixture fx, String body) {
        return fx.webhookService.receive(WebhookSigner.header(T0_SECONDS, body), body.getBytes(StandardCharsets.UTF_8));
    }

    private static Payment pendingPayment(PaymentTestFixture fx, Invoice invoice) {
        fx.gateway.scriptCharges(GatewayReplies.accepted(new ChargeReceipt("ch_2", GatewayChargeStatus.PENDING, "")));
        return fx.pay(invoice, "pay-1").record();
    }

    @Test
    @DisplayName("AC-17: charge.succeeded по платежу PENDING — APPLIED, платёж SUCCEEDED, счёт PAID в момент события")
    void succeededEventPaysInvoice() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice("org-a");
        Payment pending = pendingPayment(fx, invoice);

        WebhookReceipt receipt = deliver(fx, body("evt_1", "charge.succeeded", "ch_9", pending.id(), null));

        assertEquals(new WebhookReceipt("evt_1", WebhookOutcome.APPLIED), receipt);
        Payment paid = fx.payment(pending.id());
        assertEquals(PaymentStatus.SUCCEEDED, paid.status());
        assertEquals("ch_9", paid.chargeId());
        assertEquals(T0, paid.updatedAt());
        assertEquals(1, paid.attempts());
        Instant occurredAt = Instant.parse("2027-03-10T11:59:00Z");
        assertEquals(InvoiceStatus.PAID, fx.invoice(invoice.id()).status());
        assertEquals(occurredAt, fx.invoice(invoice.id()).paidAt());
        OutboxEvent event = fx.outboxEvents().get(0);
        assertEquals("INVOICE_PAID", event.eventType());
        assertEquals("2027-03-10T11:59:00Z", event.payload().get("paidAt"));
        assertEquals(List.of("PAYMENT_SUCCEEDED"), fx.auditTypes("PAYMENT", pending.id()));
        assertEquals(List.of("INVOICE_ISSUED", "INVOICE_PAID"), fx.auditTypes("INVOICE", invoice.id()));
        assertEquals(T0, fx.gatewayEvents.received().get("evt_1"));
    }

    @Test
    @DisplayName("AC-17: charge.declined — APPLIED, платёж FAILED с кодом, chargeId из события, счёт OPEN, outbox PAYMENT_FAILED")
    void declinedEventFailsPayment() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice("org-a");
        Payment pending = pendingPayment(fx, invoice);

        WebhookReceipt receipt = deliver(fx, body("evt_1", "charge.declined", "ch_8", pending.id(), "card_declined"));

        assertEquals(WebhookOutcome.APPLIED, receipt.outcome());
        Payment failed = fx.payment(pending.id());
        assertEquals(PaymentStatus.FAILED, failed.status());
        assertEquals("DECLINED:card_declined", failed.failureReason());
        assertEquals("ch_8", failed.chargeId());
        assertEquals(InvoiceStatus.OPEN, fx.invoice(invoice.id()).status());
        assertEquals(List.of("PAYMENT_FAILED"), fx.outboxEvents().stream().map(OutboxEvent::eventType).toList());
    }

    @Test
    @DisplayName("AC-18: повтор события — DUPLICATE без изменений; неизвестный платёж — UNKNOWN_PAYMENT; закрытый — ALREADY_FINAL")
    void repeatedUnknownAndFinalEventsChangeNothing() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice("org-a");
        Payment pending = pendingPayment(fx, invoice);
        String first = body("evt_1", "charge.succeeded", "ch_9", pending.id(), null);
        deliver(fx, first);
        Payment paid = fx.payment(pending.id());
        int outboxRows = fx.outboxEvents().size();

        assertEquals(WebhookOutcome.DUPLICATE, deliver(fx, first).outcome());
        String unknown = body("evt_2", "charge.succeeded", "ch_9", "unknown-1", null);
        assertEquals(WebhookOutcome.UNKNOWN_PAYMENT, deliver(fx, unknown).outcome());
        assertEquals(WebhookOutcome.DUPLICATE, deliver(fx, unknown).outcome());
        String late = body("evt_3", "charge.declined", "ch_9", pending.id(), "late");
        assertEquals(WebhookOutcome.ALREADY_FINAL, deliver(fx, late).outcome());
        assertEquals(WebhookOutcome.DUPLICATE, deliver(fx, late).outcome());

        assertEquals(paid, fx.payment(pending.id()));
        assertEquals(outboxRows, fx.outboxEvents().size());
        assertEquals(List.of("PAYMENT_SUCCEEDED"), fx.auditTypes("PAYMENT", pending.id()));
        assertEquals(List.of("evt_1", "evt_2", "evt_3"), List.copyOf(fx.gatewayEvents.received().keySet()));
    }

    @Test
    @DisplayName("AC-16: тело не объект — 400 body, неверное поле — 400 с именем поля; событие с 400 не сохраняется")
    void unreadableOrInvalidBodyIsRejectedAndNotStored() {
        PaymentTestFixture fx = new PaymentTestFixture();

        BillingException notObject = assertThrows(BillingException.class, () -> deliver(fx, "not-an-object"));
        BillingException badType = assertThrows(BillingException.class,
                () -> deliver(fx, body("evt_1", "charge.refunded", "ch_1", "pay-1", null)));

        assertEquals(List.of("VALIDATION", "body"), List.of(notObject.code(), notObject.detail()));
        assertEquals(List.of("VALIDATION", "type"), List.of(badType.code(), badType.detail()));
        assertTrue(fx.gatewayEvents.received().isEmpty());
    }

    @Test
    @DisplayName("AC-14: после 401 событие не сохранено — та же доставка с верной подписью даёт APPLIED")
    void rejectedSignatureStoresNothing() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Payment pending = pendingPayment(fx, fx.openInvoice("org-a"));
        String body = body("evt_1", "charge.succeeded", "ch_9", pending.id(), null);
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);

        BillingException refused = assertThrows(BillingException.class,
                () -> fx.webhookService.receive("t=" + T0_SECONDS + ",v1=" + "0".repeat(64), bytes));

        assertEquals(BillingException.Kind.UNAUTHORIZED, refused.kind());
        assertTrue(fx.gatewayEvents.received().isEmpty());
        assertEquals(PaymentStatus.PENDING, fx.payment(pending.id()).status());
        assertEquals(WebhookOutcome.APPLIED, deliver(fx, body).outcome());
    }
}
