package com.example.billing.adapter.web;

import static com.example.billing.application.PaymentTestFixture.T0;
import static com.example.billing.application.WebhookSigner.T0_SECONDS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.adapter.web.ApiViews.ErrorView;
import com.example.billing.application.BillingException;
import com.example.billing.application.ChargeReceipt;
import com.example.billing.application.GatewayChargeStatus;
import com.example.billing.application.GatewayReplies;
import com.example.billing.application.PaymentTestFixture;
import com.example.billing.application.ReconciliationReport;
import com.example.billing.application.WebhookReceipt;
import com.example.billing.application.WebhookOutcome;
import com.example.billing.application.WebhookSigner;
import com.example.billing.domain.Invoice;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.util.unit.DataSize;
import org.springframework.web.method.annotation.ExceptionHandlerMethodResolver;

@Tag("risk-contract")
@Tag("risk-infra-errors")
class PaymentWebAdapterTest {

    private static PaymentController paymentController(PaymentTestFixture fx) {
        return new PaymentController(fx.paymentService, fx.queries);
    }

    @Test
    @DisplayName("AC-1: новый платёж — 201 с полями представления; повтор — 200 replayed; PENDING — 202")
    void paymentResponsesFollowOutcome() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice("org-a");
        PaymentController controller = paymentController(fx);

        ResponseEntity<PaymentView> created = controller.pay(invoice.id(), new PaymentRequest("pay-1"));
        ResponseEntity<PaymentView> replayed = controller.pay(invoice.id(), new PaymentRequest("pay-1"));
        fx.gateway.scriptCharges(GatewayReplies.accepted(new ChargeReceipt("ch_2", GatewayChargeStatus.PENDING, "")));
        ResponseEntity<PaymentView> pending = controller.pay(fx.openInvoice("org-b").id(), new PaymentRequest("pay-1"));

        PaymentView view = created.getBody();
        assertEquals(HttpStatus.CREATED, created.getStatusCode());
        assertEquals(new PaymentView(view.id(), invoice.id(), invoice.accountId(), "120.50", "0.00", "SUCCEEDED", "ch_1",
                null, 1, "2027-03-10T12:00:00Z", "2027-03-10T12:00:00Z", false), view);
        assertEquals(HttpStatus.OK, replayed.getStatusCode());
        assertTrue(replayed.getBody().replayed());
        assertEquals(view.id(), replayed.getBody().id());
        assertEquals(HttpStatus.ACCEPTED, pending.getStatusCode());
        assertEquals("PENDING", pending.getBody().status());
        assertEquals(List.of(view.id()), controller.listByInvoice(invoice.id()).stream().map(PaymentView::id).toList());
        assertFalse(controller.get(view.id()).replayed());
        assertEquals(view, controller.get(view.id()));
    }

    @Test
    @DisplayName("AC-23: новый возврат — 201, повтор — 200 replayed, список возвратов без replayed")
    void refundResponsesFollowOutcome() {
        PaymentTestFixture fx = new PaymentTestFixture();
        String paymentId = fx.succeededPayment("org-a").id();
        RefundController controller = new RefundController(fx.refundService, fx.queries);

        ResponseEntity<RefundView> created = controller.refund(paymentId, new RefundRequest("ref-1", "30.00"));
        ResponseEntity<RefundView> replayed = controller.refund(paymentId, new RefundRequest("ref-1", "30"));

        assertEquals(HttpStatus.CREATED, created.getStatusCode());
        assertEquals(new RefundView(created.getBody().id(), paymentId, "30.00", "SUCCEEDED", "re_1", null,
                T0.toString(), T0.toString(), false), created.getBody());
        assertEquals(HttpStatus.OK, replayed.getStatusCode());
        assertTrue(replayed.getBody().replayed());
        assertEquals(List.of(created.getBody()), controller.list(paymentId));
    }

    @Test
    @DisplayName("AC-20: сверка отвечает счётчиками отчёта")
    void reconciliationViewCarriesCounters() {
        PaymentTestFixture fx = new PaymentTestFixture();
        ReconciliationController controller = new ReconciliationController(fx.reconciliation);

        assertEquals(new ReconciliationView(0, 0, 0, 0), controller.reconcile());
        assertEquals(new ReconciliationView(7, 1, 2, 3),
                PaymentViewMapper.toReconciliationView(new ReconciliationReport(7, 1, 2, 3)));
    }

    @Test
    @DisplayName("AC-17: вебхук отвечает eventId и outcome; без тела — пустой массив байт, 401 раньше разбора")
    void webhookControllerPassesRawBytes() {
        PaymentTestFixture fx = new PaymentTestFixture();
        GatewayWebhookController controller =
                new GatewayWebhookController(fx.webhookService, new WebhookBodyReader(DataSize.ofKilobytes(64)));
        String body = "eventId=evt_1&type=charge.succeeded&chargeId=ch_9&merchantReference=unknown-1"
                + "&occurredAt=2027-03-10T11:59:00Z";

        WebhookReceiptView view = controller.receive(WebhookSigner.header(T0_SECONDS, body), webhookRequest(body));
        BillingException unsigned = assertThrows(BillingException.class,
                () -> controller.receive(null, webhookRequest("")));
        BillingException emptySigned = assertThrows(BillingException.class,
                () -> controller.receive(WebhookSigner.header(T0_SECONDS, ""), webhookRequest("")));

        assertEquals(new WebhookReceiptView("evt_1", "UNKNOWN_PAYMENT"), view);
        assertEquals("INVALID_SIGNATURE", unsigned.code());
        assertEquals("eventId", emptySigned.detail());
        assertEquals(new WebhookReceiptView("e", "DUPLICATE"),
                PaymentViewMapper.toWebhookView(new WebhookReceipt("e", WebhookOutcome.DUPLICATE)));
    }

    @Test
    @DisplayName("Предел тела вебхука: тело сверх предела — 413 PAYLOAD_TOO_LARGE body, раньше проверки подписи")
    void bodyAboveLimitAnswersContentTooLarge() {
        PaymentTestFixture fx = new PaymentTestFixture();
        GatewayWebhookController controller =
                new GatewayWebhookController(fx.webhookService, new WebhookBodyReader(DataSize.ofBytes(4)));
        PayloadTooLargeException refusal =
                assertThrows(PayloadTooLargeException.class, () -> controller.receive(null, webhookRequest("12345")));

        ResponseEntity<ErrorView> response = new ApiExceptionHandler().handlePayloadTooLarge(refusal);

        assertEquals(HttpStatus.CONTENT_TOO_LARGE, response.getStatusCode());
        assertEquals(new ErrorView("PAYLOAD_TOO_LARGE", "body"), response.getBody());
        assertEquals("handlePayloadTooLarge",
                new ExceptionHandlerMethodResolver(ApiExceptionHandler.class).resolveMethod(refusal).getName());
    }

    private static MockHttpServletRequest webhookRequest(String body) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/payment-gateway/webhooks");
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        return request;
    }

    @Test
    @DisplayName("AC-42: CannotAcquireLockException и QueryTimeoutException — 409 CONCURRENT_MODIFICATION; RuntimeException не перехватывается")
    void transientDatabaseFailuresAnswerConflict() {
        ApiExceptionHandler handler = new ApiExceptionHandler();
        ExceptionHandlerMethodResolver resolver = new ExceptionHandlerMethodResolver(ApiExceptionHandler.class);

        for (RuntimeException failure : List.of(new CannotAcquireLockException("lock"),
                new QueryTimeoutException("timeout"), new ConcurrencyFailureException("conflict"))) {
            ResponseEntity<ErrorView> response = handler.handleTransientDatabaseFailure(failure);
            assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
            assertEquals(new ErrorView("CONCURRENT_MODIFICATION", "transaction"), response.getBody());
            assertEquals("handleTransientDatabaseFailure", resolver.resolveMethod(failure).getName());
        }
        assertNull(resolver.resolveMethod(new IllegalStateException("bug")));
        assertNull(resolver.resolveMethod(new RuntimeException("bug")));
    }

    @Test
    @DisplayName("AC-41: 401 содержит только код и имя поля")
    void unauthorizedAnswersCodeAndField() {
        ResponseEntity<ErrorView> response = new ApiExceptionHandler()
                .handleBilling(BillingException.unauthorized("STALE_SIGNATURE", "t"));

        assertEquals(HttpStatus.UNAUTHORIZED, response.getStatusCode());
        assertEquals(new ErrorView("STALE_SIGNATURE", "t"), response.getBody());
    }

    @Test
    @DisplayName("AC-27: представление возврата и платежа — деньги с двумя знаками, моменты ISO-8601, null без значения")
    void viewsFormatMoneyAndMoments() {
        PaymentTestFixture fx = new PaymentTestFixture();
        fx.gateway.alwaysCharge(GatewayReplies.unavailable());
        fx.setNow(Instant.parse("2027-03-10T12:00:00.123Z"));

        PaymentView view = PaymentViewMapper.toPaymentView(fx.pay(fx.openInvoice("org-a"), "pay-1").record(), true);

        assertNull(view.chargeId());
        assertNull(view.failureReason());
        assertEquals("2027-03-10T12:00:00.123Z", view.createdAt());
        assertEquals("0.00", view.refundedAmount());
        assertTrue(view.replayed());
    }
}
