package com.example.billing.application;

import static com.example.billing.application.PaymentTestFixture.T0;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.domain.Invoice;
import com.example.billing.domain.InvoiceStatus;
import com.example.billing.domain.OutboxEvent;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentLifecycle;
import com.example.billing.domain.PaymentStatus;
import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundLifecycle;
import com.example.billing.domain.RefundStatus;
import com.example.billing.domain.Resolution;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("risk-time")
@Tag("risk-state")
@Tag("risk-race")
class ReconciliationServiceTest {

    private static final Instant JUST_BEFORE = Instant.parse("2027-03-10T12:14:59Z");
    private static final Instant AT_CUTOFF = Instant.parse("2027-03-10T12:15:00Z");

    private static Payment stuckPayment(PaymentTestFixture fx, String externalRef) {
        fx.gateway.alwaysCharge(GatewayReplies.unavailable());
        Payment pending = fx.pay(fx.openInvoice(externalRef), "pay-1").record();
        fx.gateway.alwaysCharge(GatewayReplies.accepted(ScriptedGateway.CHARGED));
        return pending;
    }

    private static Refund stuckRefund(PaymentTestFixture fx) {
        Payment paid = fx.succeededPayment("org-r");
        fx.gateway.alwaysRefund(GatewayReplies.unavailable());
        Refund pending = fx.refund(paid, "ref-1", "30.00").record();
        fx.gateway.alwaysRefund(GatewayReplies.accepted(ScriptedGateway.REFUNDED));
        return pending;
    }

    @Test
    @DisplayName("AC-20: до порта stuck-after сверка ничего не проверяет и шлюз не вызывает")
    void paymentYoungerThanThresholdIsNotChecked() {
        PaymentTestFixture fx = new PaymentTestFixture();
        stuckPayment(fx, "org-a");
        int calls = fx.gateway.calls().size();
        fx.setNow(JUST_BEFORE);

        assertEquals(new ReconciliationReport(0, 0, 0, 0), fx.reconciliation.reconcile());
        assertEquals(calls, fx.gateway.calls().size());
    }

    @Test
    @DisplayName("AC-20: SUCCEEDED на пороге — платёж SUCCEEDED, счёт PAID в момент сверки, outbox и аудит")
    void succeededLookupClosesPayment() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Payment pending = stuckPayment(fx, "org-a");
        fx.gateway.scriptChargeLookups(GatewayReplies.accepted(
                new ChargeReceipt("ch_7", GatewayChargeStatus.SUCCEEDED, "")));
        fx.setNow(AT_CUTOFF);

        ReconciliationReport report = fx.reconciliation.reconcile();

        assertEquals(new ReconciliationReport(1, 1, 0, 0), report);
        Payment paid = fx.payment(pending.id());
        assertEquals(PaymentStatus.SUCCEEDED, paid.status());
        assertEquals("ch_7", paid.chargeId());
        assertEquals(3, paid.attempts());
        assertEquals(AT_CUTOFF, paid.updatedAt());
        assertEquals(InvoiceStatus.PAID, fx.invoice(pending.invoiceId()).status());
        assertEquals(AT_CUTOFF, fx.invoice(pending.invoiceId()).paidAt());
        assertEquals("2027-03-10T12:15:00Z", fx.outboxEvents().get(0).payload().get("paidAt"));
        assertEquals(List.of("PAYMENT_SUCCEEDED"), fx.auditTypes("PAYMENT", pending.id()));
        assertEquals("findCharge " + pending.id(), fx.gateway.calls().get(fx.gateway.calls().size() - 1));
    }

    @Test
    @DisplayName("AC-20: DECLINED, 404, PENDING, временная ошибка — failed, failed, stillPending, stillPending")
    void otherLookupAnswers() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Payment declined = stuckPayment(fx, "org-a");
        Payment missing = stuckPayment(fx, "org-b");
        Payment stillPending = stuckPayment(fx, "org-c");
        Payment unavailable = stuckPayment(fx, "org-d");
        fx.gateway.scriptChargeLookups(
                GatewayReplies.accepted(new ChargeReceipt("ch_6", GatewayChargeStatus.DECLINED, "expired_card")),
                GatewayReplies.notFound(),
                GatewayReplies.accepted(new ChargeReceipt("ch_5", GatewayChargeStatus.PENDING, "")),
                GatewayReplies.unavailable());
        fx.setNow(AT_CUTOFF);

        ReconciliationReport report = fx.reconciliation.reconcile();

        assertEquals(new ReconciliationReport(4, 0, 2, 2), report);
        assertEquals("DECLINED:expired_card", fx.payment(declined.id()).failureReason());
        assertEquals("ch_6", fx.payment(declined.id()).chargeId());
        assertEquals(PaymentStatus.FAILED, fx.payment(missing.id()).status());
        assertEquals("NOT_CHARGED", fx.payment(missing.id()).failureReason());
        assertNull(fx.payment(missing.id()).chargeId());
        assertEquals(stillPending, fx.payment(stillPending.id()));
        assertEquals(unavailable, fx.payment(unavailable.id()));
        assertEquals(List.of("PAYMENT_FAILED", "PAYMENT_FAILED"),
                fx.outboxEvents().stream().map(OutboxEvent::eventType).toList());
        assertEquals(List.of("NOT_CHARGED"), fx.outboxEvents().stream().map(e -> e.payload().get("reason"))
                .filter("NOT_CHARGED"::equals).toList());
        assertEquals(4, fx.gateway.calls().stream().filter(call -> call.startsWith("findCharge")).count());
    }

    @Test
    @DisplayName("AC-20: 404 по платежу, у которого шлюз уже вернул chargeId, — FAILED NOT_CHARGED, chargeId сохраняется")
    void notChargedKeepsKnownChargeId() {
        PaymentTestFixture fx = new PaymentTestFixture();
        fx.gateway.scriptCharges(GatewayReplies.accepted(new ChargeReceipt("ch_2", GatewayChargeStatus.PENDING, "")));
        Payment pending = fx.pay(fx.openInvoice("org-a"), "pay-1").record();
        fx.gateway.scriptChargeLookups(GatewayReplies.notFound());
        fx.setNow(AT_CUTOFF);

        assertEquals(new ReconciliationReport(1, 0, 1, 0), fx.reconciliation.reconcile());

        Payment failed = fx.payment(pending.id());
        assertEquals(List.of(PaymentStatus.FAILED, "NOT_CHARGED", "ch_2", 1),
                List.of(failed.status(), failed.failureReason(), failed.chargeId(), failed.attempts()));
    }

    @Test
    @DisplayName("AC-20: закрытые платежи не проверяются; закрытый вебхуком между отбором и итогом — только checked")
    void closedPaymentsAreSkippedOrCountedOnlyAsChecked() {
        PaymentTestFixture fx = new PaymentTestFixture();
        fx.succeededPayment("org-paid");
        Payment raced = stuckPayment(fx, "org-a");
        fx.gateway.scriptChargeLookups(GatewayReplies.accepted(
                new ChargeReceipt("ch_7", GatewayChargeStatus.SUCCEEDED, "")));
        fx.payments.closeOnNextTransition(current -> PaymentLifecycle.resolve(current,
                new Resolution<>(PaymentStatus.SUCCEEDED, "ch_hook", null), current.attempts(), T0));
        fx.setNow(AT_CUTOFF);

        ReconciliationReport report = fx.reconciliation.reconcile();

        assertEquals(new ReconciliationReport(1, 0, 0, 0), report);
        assertEquals("ch_hook", fx.payment(raced.id()).chargeId());
        assertEquals(1, fx.gateway.calls().stream().filter(call -> call.startsWith("findCharge")).count());
        assertEquals(InvoiceStatus.OPEN, fx.invoice(raced.invoiceId()).status());
    }

    @Test
    @DisplayName("AC-21: возврат SUCCEEDED — возврат закрыт, платёж и outbox как у возврата; счётчики суммируют платежи и возвраты")
    void succeededRefundLookupClosesRefund() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Refund pending = stuckRefund(fx);
        stuckPayment(fx, "org-other");
        fx.gateway.scriptRefundLookups(GatewayReplies.accepted(
                new RefundReceipt("re_7", GatewayRefundStatus.SUCCEEDED)));
        fx.setNow(AT_CUTOFF);

        ReconciliationReport report = fx.reconciliation.reconcile();

        assertEquals(new ReconciliationReport(2, 1, 0, 1), report);
        Refund refunded = fx.refunds.findById(pending.id()).orElseThrow();
        assertEquals(RefundStatus.SUCCEEDED, refunded.status());
        assertEquals("re_7", refunded.gatewayRefundId());
        assertEquals(AT_CUTOFF, refunded.updatedAt());
        Payment payment = fx.payment(pending.paymentId());
        assertEquals(PaymentStatus.PARTIALLY_REFUNDED, payment.status());
        assertEquals("30.00", payment.refundedAmount().toString());
        assertEquals("PAYMENT_REFUNDED", fx.outboxEvents().get(fx.outboxEvents().size() - 1).eventType());
        assertEquals("findRefund " + pending.id(), fx.gateway.calls().get(fx.gateway.calls().size() - 1));
    }

    @Test
    @DisplayName("AC-21: возврат FAILED, 404, временная ошибка — FAILED, NOT_REFUNDED, без изменений; платёж не меняется")
    void otherRefundLookupAnswers() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Payment paid = fx.succeededPayment("org-r");
        fx.gateway.alwaysRefund(GatewayReplies.unavailable());
        Refund failed = fx.refund(paid, "ref-1", "10.00").record();
        Refund missing = fx.refund(paid, "ref-2", "10.00").record();
        Refund unavailable = fx.refund(paid, "ref-3", "10.00").record();
        fx.gateway.scriptRefundLookups(GatewayReplies.accepted(new RefundReceipt("re_2", GatewayRefundStatus.FAILED)),
                GatewayReplies.notFound(), GatewayReplies.unavailable());
        int outboxRows = fx.outboxEvents().size();
        fx.setNow(AT_CUTOFF);

        ReconciliationReport report = fx.reconciliation.reconcile();

        assertEquals(new ReconciliationReport(3, 0, 2, 1), report);
        assertEquals(List.of(RefundStatus.FAILED, "FAILED", "re_2"), List.of(
                fx.refunds.findById(failed.id()).orElseThrow().status(),
                fx.refunds.findById(failed.id()).orElseThrow().failureReason(),
                fx.refunds.findById(failed.id()).orElseThrow().gatewayRefundId()));
        assertEquals("NOT_REFUNDED", fx.refunds.findById(missing.id()).orElseThrow().failureReason());
        assertEquals(unavailable, fx.refunds.findById(unavailable.id()).orElseThrow());
        assertEquals(paid, fx.payment(paid.id()));
        assertEquals(outboxRows, fx.outboxEvents().size());
    }

    @Test
    @DisplayName("AC-21: возврат, закрытый другим путём между отбором и итогом, учитывается только в checked")
    void refundClosedElsewhereCountsOnlyAsChecked() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Refund pending = stuckRefund(fx);
        fx.gateway.scriptRefundLookups(GatewayReplies.accepted(new RefundReceipt("re_7", GatewayRefundStatus.FAILED)));
        fx.refunds.closeOnNextTransition(current -> RefundLifecycle.resolve(current,
                new Resolution<>(RefundStatus.SUCCEEDED, "re_other", null), T0));
        fx.setNow(AT_CUTOFF);

        ReconciliationReport report = fx.reconciliation.reconcile();

        assertEquals(new ReconciliationReport(1, 0, 0, 0), report);
        assertEquals("re_other", fx.refunds.findById(pending.id()).orElseThrow().gatewayRefundId());
        assertTrue(fx.outboxEvents().stream().noneMatch(e -> "PAYMENT_REFUNDED".equals(e.eventType())));
    }
}
