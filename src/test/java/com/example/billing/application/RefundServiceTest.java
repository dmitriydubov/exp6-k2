package com.example.billing.application;

import static com.example.billing.application.PaymentTestFixture.T0;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.adapter.web.PaymentViewMapper;
import com.example.billing.domain.InvoiceStatus;
import com.example.billing.domain.OutboxEvent;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundLifecycle;
import com.example.billing.domain.RefundStatus;
import com.example.billing.domain.Resolution;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

@Tag("risk-money")
@Tag("risk-race")
@Tag("risk-replay")
@Tag("risk-state")
@Tag("risk-atomicity")
class RefundServiceTest {

    private static BillingException refused(PaymentTestFixture fx, String paymentId, String key, String amount) {
        return assertThrows(BillingException.class,
                () -> fx.refundService.refund(new CreateRefundCommand(paymentId, key, amount)));
    }

    @Test
    @DisplayName("AC-23: возвраты 30.00 и 90.50 — PARTIALLY_REFUNDED, затем REFUNDED; outbox и аудит PAYMENT_REFUNDED; 0.01 сверх — 422")
    void partialAndFullRefunds() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Payment payment = fx.succeededPayment("org-a");

        IdempotentResult<Refund> first = fx.refund(payment, "ref-1", "30.00");

        Refund refund = first.record();
        assertFalse(first.replayed());
        assertEquals(List.of(payment.id(), "ref-1", "30.00", RefundStatus.SUCCEEDED, "re_1"), List.of(refund.paymentId(),
                refund.idempotencyKey(), refund.amount().toString(), refund.status(), refund.gatewayRefundId()));
        assertNull(refund.failureReason());
        assertEquals(List.of(T0, T0), List.of(refund.createdAt(), refund.updatedAt()));
        assertEquals(refund, fx.refunds.findById(refund.id()).orElseThrow());
        assertEquals("refund " + refund.id() + " ch_1", fx.gateway.calls().get(1));
        Payment partially = fx.payment(payment.id());
        assertEquals(PaymentStatus.PARTIALLY_REFUNDED, partially.status());
        assertEquals("30.00", partially.refundedAmount().toString());
        OutboxEvent event = fx.outboxEvents().get(1);
        assertEquals(List.of("PAYMENT", payment.id(), "PAYMENT_REFUNDED"),
                List.of(event.aggregateType(), event.aggregateId(), event.eventType()));
        assertEquals(List.of("paymentId", payment.id(), "refundId", refund.id(), "amount", "30.00",
                "refundedTotal", "30.00"), event.payload().entrySet().stream()
                .flatMap(entry -> java.util.stream.Stream.of(entry.getKey(), entry.getValue())).toList());
        assertEquals(List.of("PAYMENT_SUCCEEDED", "PAYMENT_REFUNDED"), fx.auditTypes("PAYMENT", payment.id()));
        assertEquals("refundId=" + refund.id() + ",amount=30.00,refundedTotal=30.00",
                fx.audit("PAYMENT", payment.id()).get(1).payload());
        assertEquals(InvoiceStatus.PAID, fx.invoice(payment.invoiceId()).status());

        Refund second = fx.refund(payment, "ref-2", "90.50").record();

        assertEquals(RefundStatus.SUCCEEDED, second.status());
        assertEquals(PaymentStatus.REFUNDED, fx.payment(payment.id()).status());
        assertEquals("120.50", fx.payment(payment.id()).refundedAmount().toString());
        assertEquals("120.50", fx.outboxEvents().get(2).payload().get("refundedTotal"));
        BillingException beyond = refused(fx, payment.id(), "ref-3", "0.01");
        assertEquals(List.of("PAYMENT_NOT_REFUNDABLE", "REFUNDED"), List.of(beyond.code(), beyond.detail()));
        assertEquals(BillingException.Kind.UNPROCESSABLE, beyond.kind());
    }

    @Test
    @DisplayName("AC-24: ответ FAILED — возврат FAILED с причиной FAILED, платёж не меняется, outbox нет")
    void failedRefundLeavesPayment() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Payment payment = fx.succeededPayment("org-a");
        fx.gateway.scriptRefunds(GatewayReplies.accepted(new RefundReceipt("re_2", GatewayRefundStatus.FAILED)));

        IdempotentResult<Refund> result = fx.refund(payment, "ref-1", "30.00");

        assertEquals(List.of(RefundStatus.FAILED, "FAILED", "re_2"), List.of(result.record().status(),
                result.record().failureReason(), result.record().gatewayRefundId()));
        assertEquals(HttpStatus.CREATED, PaymentViewMapper.toRefundResponse(result).getStatusCode());
        assertEquals(payment, fx.payment(payment.id()));
        assertEquals(1, fx.outboxEvents().size());
        assertEquals(List.of("PAYMENT_SUCCEEDED"), fx.auditTypes("PAYMENT", payment.id()));
    }

    @ParameterizedTest(name = "AC-24: ответ {0} на возврат — один вызов, FAILED GATEWAY_REJECTED:{0}")
    @ValueSource(ints = {400, 409, 422})
    void rejectedRefundFailsWithoutRepeats(int httpStatus) {
        PaymentTestFixture fx = new PaymentTestFixture();
        Payment payment = fx.succeededPayment("org-a");
        fx.gateway.alwaysRefund(GatewayReplies.rejected(httpStatus));

        Refund refund = fx.refund(payment, "ref-1", "30.00").record();

        assertEquals(RefundStatus.FAILED, refund.status());
        assertEquals("GATEWAY_REJECTED:" + httpStatus, refund.failureReason());
        assertNull(refund.gatewayRefundId());
        assertEquals(2, fx.gateway.calls().size());
        assertEquals(payment, fx.payment(payment.id()));
    }

    @Test
    @DisplayName("AC-24: временная ошибка, затем успех — два вызова; всегда временная — три вызова, возврат PENDING, 202")
    void temporaryFailuresAreRepeated() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Payment payment = fx.succeededPayment("org-a");
        fx.gateway.scriptRefunds(GatewayReplies.unavailable());

        Refund recovered = fx.refund(payment, "ref-1", "30.00").record();

        assertEquals(RefundStatus.SUCCEEDED, recovered.status());
        assertEquals(List.of("refund " + recovered.id() + " ch_1", "refund " + recovered.id() + " ch_1"),
                fx.gateway.calls().subList(1, 3));
        fx.gateway.alwaysRefund(GatewayReplies.unavailable());

        IdempotentResult<Refund> pending = fx.refund(payment, "ref-2", "30.00");

        assertEquals(RefundStatus.PENDING, pending.record().status());
        assertEquals(HttpStatus.ACCEPTED, PaymentViewMapper.toRefundResponse(pending).getStatusCode());
        assertEquals(6, fx.gateway.calls().size());
        assertEquals("30.00", fx.payment(payment.id()).refundedAmount().toString());
        assertEquals(PaymentStatus.PARTIALLY_REFUNDED, fx.payment(payment.id()).status());
    }

    @Test
    @DisplayName("AC-25: повтор ref-1 с 30.00 и 30 — тот же возврат без вызова; другая сумма — 409; после REFUNDED — 200")
    void refundReplayComparesAmountAsMoney() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Payment payment = fx.succeededPayment("org-a");
        Refund refund = fx.refund(payment, "ref-1", "30.00").record();
        int calls = fx.gateway.calls().size();

        IdempotentResult<Refund> same = fx.refund(payment, "ref-1", "30.00");
        IdempotentResult<Refund> unscaled = fx.refund(payment, " ref-1 ", "30");
        BillingException conflict = refused(fx, payment.id(), "ref-1", "31.00");

        assertTrue(same.replayed());
        assertEquals(refund, same.record());
        assertEquals(refund, unscaled.record());
        assertTrue(unscaled.replayed());
        assertEquals(calls, fx.gateway.calls().size());
        assertEquals(List.of(BillingException.Kind.CONFLICT, "IDEMPOTENCY_CONFLICT", "ref-1"),
                List.of(conflict.kind(), conflict.code(), conflict.detail()));

        fx.refund(payment, "ref-2", "90.50");
        IdempotentResult<Refund> afterFull = fx.refund(payment, "ref-1", "30.00");

        assertTrue(afterFull.replayed());
        assertEquals(refund, afterFull.record());
    }

    @Test
    @DisplayName("AC-26: валидация paymentId, ключа и суммы по порядку; шлюз не вызывается")
    void validatesPaymentIdKeyAndAmount() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Payment payment = fx.succeededPayment("org-a");

        assertEquals("paymentId", refused(fx, "bad id", null, null).detail());
        for (String key : new String[] {null, "", "   ", "k".repeat(65), "bad key"}) {
            assertEquals("idempotencyKey", refused(fx, payment.id(), key, "x").detail());
        }
        for (String amount : new String[] {null, "0.00", "-1.00", "30.001", "abc", "1E+20000000", "1000000000000.00"}) {
            assertEquals("amount", refused(fx, payment.id(), "ref-1", amount).detail());
        }
        assertEquals("amount", refused(fx, "unknown-payment", "ref-1", "abc").detail());
        assertEquals(1, fx.gateway.calls().size());
        assertTrue(fx.refunds.all().isEmpty());
    }

    @Test
    @DisplayName("AC-26: неизвестный платёж — 404 с paymentId; платёж PENDING, FAILED, REFUNDED — 422 со статусом")
    void unknownOrNonRefundablePayment() {
        PaymentTestFixture fx = new PaymentTestFixture();
        fx.gateway.scriptCharges(GatewayReplies.unavailable(), GatewayReplies.unavailable(), GatewayReplies.unavailable(),
                GatewayReplies.rejected(422));
        Payment pending = fx.pay(fx.openInvoice("org-a"), "pay-1").record();
        Payment failed = fx.pay(fx.openInvoice("org-b"), "pay-1").record();

        BillingException missing = refused(fx, "unknown-payment", "ref-1", "0.01");
        BillingException notSettled = refused(fx, pending.id(), "ref-1", "0.01");
        BillingException notPaid = refused(fx, failed.id(), "ref-1", "0.01");

        assertEquals(List.of(BillingException.Kind.NOT_FOUND, "unknown-payment"), List.of(missing.kind(), missing.detail()));
        assertEquals(List.of("PAYMENT_NOT_REFUNDABLE", "PENDING"), List.of(notSettled.code(), notSettled.detail()));
        assertEquals(List.of("PAYMENT_NOT_REFUNDABLE", "FAILED"), List.of(notPaid.code(), notPaid.detail()));
        assertTrue(fx.refunds.all().isEmpty());
    }

    @Test
    @DisplayName("AC-26: остаток учитывает возвраты SUCCEEDED и PENDING — 40.51 отвергнут с остатком 40.50, 40.50 проходит")
    void refundableBalanceCountsPendingRefunds() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Payment payment = fx.succeededPayment("org-a");
        fx.refund(payment, "ref-1", "30.00");
        fx.gateway.scriptRefunds(GatewayReplies.unavailable(), GatewayReplies.unavailable(), GatewayReplies.unavailable());
        fx.refund(payment, "ref-2", "50.00");
        int calls = fx.gateway.calls().size();

        BillingException exceeds = refused(fx, payment.id(), "ref-3", "40.51");

        assertEquals(List.of("REFUND_EXCEEDS_PAYMENT", "40.50"), List.of(exceeds.code(), exceeds.detail()));
        assertEquals(calls, fx.gateway.calls().size());
        assertEquals(2, fx.refunds.all().size());
        assertEquals(RefundStatus.SUCCEEDED, fx.refund(payment, "ref-4", "40.50").record().status());
    }

    @Test
    @DisplayName("AC-27: возвраты платежа — в порядке создания; платёж без возвратов — пусто; неизвестный — 404")
    void listsRefundsOfPayment() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Payment payment = fx.succeededPayment("org-a");
        Payment other = fx.succeededPayment("org-b");
        Refund first = fx.refund(payment, "ref-1", "10.00").record();
        Refund second = fx.refund(payment, "ref-2", "20.00").record();

        assertEquals(List.of(first, second), fx.refundService.listByPayment(payment.id()));
        assertTrue(fx.refundService.listByPayment(other.id()).isEmpty());
        BillingException missing = assertThrows(BillingException.class, () -> fx.refundService.listByPayment("nope"));
        assertEquals(List.of(BillingException.Kind.NOT_FOUND, "nope"), List.of(missing.kind(), missing.detail()));
        BillingException invalid = assertThrows(BillingException.class, () -> fx.refundService.listByPayment("a b"));
        assertEquals("paymentId", invalid.detail());
    }

    @Test
    @DisplayName("AC-37: шаг итога нашёл возврат закрытым — платёж, outbox и аудит не меняются, ответ — текущее состояние")
    void settlementOfClosedRefundWritesNothing() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Payment payment = fx.succeededPayment("org-a");
        fx.refunds.closeOnNextTransition(current -> RefundLifecycle.resolve(current,
                new Resolution<>(RefundStatus.FAILED, "re_9", "NOT_REFUNDED"), T0));

        IdempotentResult<Refund> result = fx.refund(payment, "ref-1", "30.00");

        assertEquals(List.of(RefundStatus.FAILED, "re_9"), List.of(result.record().status(), result.record().gatewayRefundId()));
        assertEquals(HttpStatus.CREATED, PaymentViewMapper.toRefundResponse(result).getStatusCode());
        assertEquals(payment, fx.payment(payment.id()));
        assertEquals(1, fx.outboxEvents().size());
        assertEquals(List.of("PAYMENT_SUCCEEDED"), fx.auditTypes("PAYMENT", payment.id()));
    }
}
