package com.example.billing.application;

import static com.example.billing.application.PaymentTestFixture.T0;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.domain.Invoice;
import com.example.billing.domain.InvoiceStatus;
import com.example.billing.domain.OutboxEvent;
import com.example.billing.adapter.web.PaymentViewMapper;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentLifecycle;
import com.example.billing.domain.PaymentStatus;
import com.example.billing.domain.Resolution;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

@Tag("risk-race")
@Tag("risk-replay")
@Tag("risk-atomicity")
@Tag("risk-state")
class PaymentServiceTest {

    private static Map<String, String> payload(String... keyValues) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put(keyValues[i], keyValues[i + 1]);
        }
        return map;
    }

    private static String invalidDetail(PaymentTestFixture fx, String invoiceId, String key) {
        BillingException refusal = assertThrows(BillingException.class,
                () -> fx.paymentService.pay(new CreatePaymentCommand(invoiceId, key)));
        assertEquals(BillingException.Kind.INVALID, refusal.kind());
        assertEquals("VALIDATION", refusal.code());
        return refusal.detail();
    }

    @Test
    @DisplayName("AC-1: успешное списание — платёж SUCCEEDED, счёт PAID, outbox INVOICE_PAID и два события аудита")
    void succeededChargePaysInvoice() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice("org-a");

        IdempotentResult<Payment> result = fx.pay(invoice, "pay-1");

        Payment payment = result.record();
        assertFalse(result.replayed());
        assertEquals(invoice.id(), payment.invoiceId());
        assertEquals(invoice.accountId(), payment.accountId());
        assertEquals("pay-1", payment.idempotencyKey());
        assertEquals("120.50", payment.amount().toString());
        assertEquals("0.00", payment.refundedAmount().toString());
        assertEquals(PaymentStatus.SUCCEEDED, payment.status());
        assertEquals("ch_1", payment.chargeId());
        assertNull(payment.failureReason());
        assertEquals(1, payment.attempts());
        assertEquals(T0, payment.createdAt());
        assertEquals(T0, payment.updatedAt());
        assertEquals(payment, fx.payment(payment.id()));
        assertEquals(List.of("charge " + payment.id()), fx.gateway.calls());
        assertEquals(InvoiceStatus.PAID, fx.invoice(invoice.id()).status());
        assertEquals(T0, fx.invoice(invoice.id()).paidAt());
        OutboxEvent event = fx.outboxEvents().get(0);
        assertEquals(1, fx.outboxEvents().size());
        assertEquals("INVOICE", event.aggregateType());
        assertEquals(invoice.id(), event.aggregateId());
        assertEquals("INVOICE_PAID", event.eventType());
        assertEquals(T0, event.createdAt());
        Map<String, String> expected = payload("invoiceId", invoice.id(), "accountId", invoice.accountId(),
                "subscriptionId", invoice.subscriptionId(), "paymentId", payment.id(), "amount", "120.50",
                "paidAt", "2027-03-10T12:00:00Z");
        assertEquals(List.copyOf(expected.entrySet()), List.copyOf(event.payload().entrySet()));
        assertEquals(List.of("PAYMENT_SUCCEEDED"), fx.auditTypes("PAYMENT", payment.id()));
        assertEquals("invoiceId=" + invoice.id() + ",amount=120.50,chargeId=ch_1",
                fx.audit("PAYMENT", payment.id()).get(0).payload());
        assertEquals(List.of("INVOICE_ISSUED", "INVOICE_PAID"), fx.auditTypes("INVOICE", invoice.id()));
        assertEquals("total=120.50", fx.audit("INVOICE", invoice.id()).get(1).payload());
    }

    @Test
    @DisplayName("AC-3: ответ PENDING — платёж остаётся PENDING с chargeId, счёт OPEN, outbox и аудит не пишутся")
    void pendingChargeKeepsPaymentPending() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice("org-a");
        fx.gateway.scriptCharges(GatewayReplies.accepted(
                new ChargeReceipt("ch_2", GatewayChargeStatus.PENDING, "")));

        Payment payment = fx.pay(invoice, "pay-1").record();

        assertEquals(PaymentStatus.PENDING, payment.status());
        assertEquals("ch_2", payment.chargeId());
        assertEquals(1, payment.attempts());
        assertNull(payment.failureReason());
        assertEquals(payment, fx.payment(payment.id()));
        assertEquals(InvoiceStatus.OPEN, fx.invoice(invoice.id()).status());
        assertTrue(fx.outboxEvents().isEmpty());
        assertTrue(fx.auditTypes("PAYMENT", payment.id()).isEmpty());
    }

    @Test
    @DisplayName("AC-4: отказ DECLINED — платёж FAILED с кодом, счёт OPEN, outbox PAYMENT_FAILED; новая попытка проходит")
    void declinedChargeFailsPaymentAndAllowsNewAttempt() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice("org-a");
        fx.gateway.scriptCharges(GatewayReplies.accepted(
                new ChargeReceipt("ch_3", GatewayChargeStatus.DECLINED, "insufficient_funds")));

        Payment failed = fx.pay(invoice, "pay-1").record();

        assertEquals(PaymentStatus.FAILED, failed.status());
        assertEquals("DECLINED:insufficient_funds", failed.failureReason());
        assertEquals("ch_3", failed.chargeId());
        assertEquals(1, failed.attempts());
        assertEquals(failed, fx.payment(failed.id()));
        assertEquals(InvoiceStatus.OPEN, fx.invoice(invoice.id()).status());
        assertNull(fx.invoice(invoice.id()).paidAt());
        OutboxEvent event = fx.outboxEvents().get(0);
        assertEquals(List.of("PAYMENT", failed.id(), "PAYMENT_FAILED", T0),
                List.of(event.aggregateType(), event.aggregateId(), event.eventType(), event.createdAt()));
        assertEquals(List.copyOf(payload("paymentId", failed.id(), "invoiceId", invoice.id(),
                "reason", "DECLINED:insufficient_funds").entrySet()), List.copyOf(event.payload().entrySet()));
        assertTrue(fx.auditTypes("PAYMENT", failed.id()).isEmpty());

        Payment second = fx.pay(invoice, "pay-2").record();

        assertEquals(PaymentStatus.SUCCEEDED, second.status());
        assertEquals(InvoiceStatus.PAID, fx.invoice(invoice.id()).status());
    }

    @Test
    @DisplayName("AC-4: отказ без declineCode даёт причину DECLINED:")
    void declineWithoutCodeKeepsEmptyCode() {
        PaymentTestFixture fx = new PaymentTestFixture();
        fx.gateway.scriptCharges(GatewayReplies.accepted(new ChargeReceipt("ch_3", GatewayChargeStatus.DECLINED, "")));

        Payment failed = fx.pay(fx.openInvoice("org-a"), "pay-1").record();

        assertEquals("DECLINED:", failed.failureReason());
        assertEquals("DECLINED:", fx.outboxEvents().get(0).payload().get("reason"));
    }

    @ParameterizedTest(name = "AC-5: ответ шлюза {0} — один вызов, FAILED GATEWAY_REJECTED:{0}")
    @ValueSource(ints = {400, 409, 422})
    void rejectedChargeFailsWithoutRepeats(int httpStatus) {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice("org-a");
        fx.gateway.alwaysCharge(GatewayReplies.rejected(httpStatus));

        Payment failed = fx.pay(invoice, "pay-1").record();

        assertEquals(1, fx.gateway.calls().size());
        assertTrue(fx.pause.pauses().isEmpty());
        assertEquals(PaymentStatus.FAILED, failed.status());
        assertEquals("GATEWAY_REJECTED:" + httpStatus, failed.failureReason());
        assertNull(failed.chargeId());
        assertEquals(1, failed.attempts());
        assertEquals("GATEWAY_REJECTED:" + httpStatus, fx.outboxEvents().get(0).payload().get("reason"));
        assertEquals("PAYMENT_FAILED", fx.outboxEvents().get(0).eventType());
        assertEquals(InvoiceStatus.OPEN, fx.invoice(invoice.id()).status());
    }

    @Test
    @DisplayName("AC-7: временная ошибка на каждом вызове — max-attempts вызовов, платёж PENDING без chargeId")
    void exhaustedRepeatsLeavePaymentPending() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice("org-a");
        fx.gateway.alwaysCharge(GatewayReplies.unavailable());

        Payment pending = fx.pay(invoice, "pay-1").record();

        assertEquals(3, fx.gateway.calls().size());
        assertEquals(PaymentStatus.PENDING, pending.status());
        assertNull(pending.chargeId());
        assertNull(pending.failureReason());
        assertEquals(3, pending.attempts());
        assertEquals(pending, fx.payment(pending.id()));
        assertEquals(InvoiceStatus.OPEN, fx.invoice(invoice.id()).status());
        assertTrue(fx.outboxEvents().isEmpty());
    }

    @Test
    @DisplayName("AC-7: при max-attempts 1 — один вызов, attempts 1")
    void singleAttemptPolicyCallsOnce() {
        PaymentTestFixture fx = new PaymentTestFixture(new RetryPolicy(1, Duration.ofMillis(200)));
        fx.gateway.alwaysCharge(GatewayReplies.unavailable());

        Payment pending = fx.pay(fx.openInvoice("org-a"), "pay-1").record();

        assertEquals(1, fx.gateway.calls().size());
        assertEquals(1, pending.attempts());
        assertTrue(fx.pause.pauses().isEmpty());
    }

    @Test
    @DisplayName("AC-10: повтор ключа после успеха и после отказа — тот же платёж, replayed, без вызовов и записей")
    void replayReturnsCurrentStateWithoutSideEffects() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice paidInvoice = fx.openInvoice("org-a");
        Payment succeeded = fx.pay(paidInvoice, "pay-1").record();
        Invoice declinedInvoice = fx.openInvoice("org-b");
        fx.gateway.scriptCharges(GatewayReplies.accepted(new ChargeReceipt("ch_3", GatewayChargeStatus.DECLINED, "x")));
        Payment failed = fx.pay(declinedInvoice, "pay-1").record();
        int calls = fx.gateway.calls().size();
        int outboxRows = fx.outboxEvents().size();

        IdempotentResult<Payment> replayOfSuccess = fx.pay(paidInvoice, " pay-1 ");
        IdempotentResult<Payment> replayOfFailure = fx.pay(declinedInvoice, "pay-1");

        assertTrue(replayOfSuccess.replayed());
        assertEquals(succeeded, replayOfSuccess.record());
        assertTrue(replayOfFailure.replayed());
        assertEquals(failed, replayOfFailure.record());
        assertEquals(calls, fx.gateway.calls().size());
        assertEquals(outboxRows, fx.outboxEvents().size());
        assertEquals(List.of("PAYMENT_SUCCEEDED"), fx.auditTypes("PAYMENT", succeeded.id()));
        assertEquals(1, fx.payments.findByInvoice(paidInvoice.id()).size());
    }

    @Test
    @DisplayName("AC-11: валидация — invoiceId раньше ключа, ключ обязателен, 1–64 символа, формат ключа сервиса")
    void validatesInvoiceIdThenKey() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice("org-a");

        assertEquals("invoiceId", invalidDetail(fx, "bad id", null));
        assertEquals("invoiceId", invalidDetail(fx, "bad id", "pay-1"));
        for (String key : new String[] {null, "", "   ", "k".repeat(65), "bad key"}) {
            assertEquals("idempotencyKey", invalidDetail(fx, invoice.id(), key));
        }
        assertEquals("idempotencyKey", invalidDetail(fx, "unknown-invoice", "bad key"));
        assertTrue(fx.gateway.calls().isEmpty());
        assertTrue(fx.payments.all().isEmpty());

        Payment longKey = fx.pay(invoice, "k".repeat(64)).record();
        assertEquals("k".repeat(64), longKey.idempotencyKey());
    }

    @Test
    @DisplayName("AC-11: неизвестный счёт — 404 NOT_FOUND с invoiceId")
    void unknownInvoiceIsNotFound() {
        PaymentTestFixture fx = new PaymentTestFixture();

        BillingException missing = assertThrows(BillingException.class,
                () -> fx.paymentService.pay(new CreatePaymentCommand("unknown-invoice", "pay-1")));

        assertEquals(BillingException.Kind.NOT_FOUND, missing.kind());
        assertEquals("unknown-invoice", missing.detail());
        assertTrue(fx.gateway.calls().isEmpty());
    }

    @Test
    @DisplayName("AC-11: счёт PAID или VOID — 422 INVOICE_NOT_OPEN со статусом счёта, шлюз не вызывается")
    void closedInvoiceIsNotPayable() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice paid = fx.openInvoice("org-a");
        fx.billing.invoiceService.pay(paid.id());
        Invoice voided = fx.openInvoice("org-b");
        fx.billing.invoiceService.voidInvoice(voided.id());

        BillingException paidRefusal = assertThrows(BillingException.class, () -> fx.pay(paid, "pay-1"));
        BillingException voidRefusal = assertThrows(BillingException.class, () -> fx.pay(voided, "pay-1"));

        assertEquals(List.of("INVOICE_NOT_OPEN", "PAID"), List.of(paidRefusal.code(), paidRefusal.detail()));
        assertEquals(List.of("INVOICE_NOT_OPEN", "VOID"), List.of(voidRefusal.code(), voidRefusal.detail()));
        assertEquals(BillingException.Kind.UNPROCESSABLE, paidRefusal.kind());
        assertTrue(fx.gateway.calls().isEmpty());
        assertTrue(fx.payments.all().isEmpty());
    }

    @Test
    @DisplayName("AC-11: у счёта платёж PENDING с другим ключом — 409 PAYMENT_IN_PROGRESS с его id")
    void pendingPaymentBlocksAnotherKey() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice("org-a");
        fx.gateway.alwaysCharge(GatewayReplies.unavailable());
        Payment pending = fx.pay(invoice, "pay-1").record();
        int calls = fx.gateway.calls().size();

        BillingException conflict = assertThrows(BillingException.class, () -> fx.pay(invoice, "pay-2"));

        assertEquals(BillingException.Kind.CONFLICT, conflict.kind());
        assertEquals("PAYMENT_IN_PROGRESS", conflict.code());
        assertEquals(pending.id(), conflict.detail());
        assertEquals(calls, fx.gateway.calls().size());
        assertEquals(1, fx.payments.all().size());
    }

    @Test
    @DisplayName("Успешное списание по счёту, который уже не OPEN, — шаг итога падает до записи счёта, outbox и аудита")
    void succeededChargeOfClosedInvoiceFailsTheStep() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice("org-a");
        fx.gateway.alwaysCharge(GatewayReplies.unavailable());
        Payment pending = fx.pay(invoice, "pay-1").record();
        fx.billing.invoices.updateStatus(invoice.id(), InvoiceStatus.VOID, null);
        PaymentSettlement settlement = new PaymentSettlement(
                new Resolution<>(PaymentStatus.SUCCEEDED, "ch_1", null), java.util.OptionalInt.of(1), T0);

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> fx.paymentLedger.settle(pending, settlement));

        assertTrue(failure.getMessage().contains(invoice.id()));
        assertEquals(InvoiceStatus.VOID, fx.invoice(invoice.id()).status());
        assertTrue(fx.outboxEvents().isEmpty());
        assertTrue(fx.auditTypes("PAYMENT", pending.id()).isEmpty());
    }

    @Test
    @DisplayName("AC-37: шаг итога нашёл платёж закрытым — счёт, outbox и аудит не пишутся, ответ — текущее состояние")
    void settlementOfClosedPaymentWritesNothing() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice("org-a");
        fx.payments.closeOnNextTransition(current -> PaymentLifecycle.resolve(current,
                new Resolution<>(PaymentStatus.FAILED, "ch_9", "DECLINED:card_declined"), 0, T0));

        IdempotentResult<Payment> result = fx.pay(invoice, "pay-1");

        assertEquals(PaymentStatus.FAILED, result.record().status());
        assertEquals("ch_9", result.record().chargeId());
        assertEquals(0, result.record().attempts());
        assertFalse(result.replayed());
        assertEquals(HttpStatus.CREATED, PaymentViewMapper.toPaymentResponse(result).getStatusCode());
        assertEquals(InvoiceStatus.OPEN, fx.invoice(invoice.id()).status());
        assertTrue(fx.outboxEvents().isEmpty());
        assertTrue(fx.auditTypes("PAYMENT", result.record().id()).isEmpty());
        assertEquals(List.of("INVOICE_ISSUED"), fx.auditTypes("INVOICE", invoice.id()));
    }
}
