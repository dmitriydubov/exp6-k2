package com.example.billing.payment;

import static com.example.billing.application.WebhookSigner.T0_SECONDS;
import static com.example.billing.support.GatewayStub.CHARGE;
import static com.example.billing.support.GatewayStub.CHARGE_LOOKUP;
import static com.example.billing.support.GatewayStub.REFUND;
import static com.example.billing.support.GatewayStub.REFUND_LOOKUP;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;

import com.example.billing.application.AuditEventRepository;
import com.example.billing.application.WebhookSigner;
import com.example.billing.support.GatewayStub.Reply;
import com.example.billing.support.PaymentApiSupport;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;

@Tag("risk-atomicity")
class SettlementRollbackTest extends PaymentApiSupport {

    private static final Instant AFTER_THRESHOLD = Instant.parse("2027-03-10T12:15:00Z");
    private static final String SUCCEEDED_LOOKUP = "{\"chargeId\":\"ch_7\",\"status\":\"SUCCEEDED\",\"declineCode\":null}";

    @MockitoSpyBean
    private AuditEventRepository auditEvents;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registerProperties(registry, Map.of());
    }

    private void failAuditOf(String eventType) {
        doThrow(new IllegalStateException("audit store unavailable"))
                .when(auditEvents).append(argThat(event -> eventType.equals(event.eventType())));
    }

    private void restoreAudit() {
        doCallRealMethod().when(auditEvents).append(argThat(event -> true));
    }

    private JsonNode onlyPayment(String invoiceId) {
        JsonNode payments = get("/api/invoices/" + invoiceId + "/payments").json();
        assertEquals(1, payments.size());
        return payments.get(0);
    }

    private void assertNothingSettled(Invoice invoice, String paymentId) {
        assertEquals("PENDING", get("/api/payments/" + paymentId).text("status"));
        assertEquals("OPEN", get("/api/invoices/" + invoice.id()).text("status"));
        assertEquals(0, rows("outbox_events"));
        assertTrue(auditTypes("PAYMENT", paymentId).isEmpty());
        assertEquals(List.of("INVOICE_ISSUED"), auditTypes("INVOICE", invoice.id()));
    }

    private void reconcileSucceeds(String route, String body) {
        clock.set(AFTER_THRESHOLD);
        GATEWAY.always(route, Reply.json(200, body));
        assertEquals(1, post("/api/payments/reconcile", "").json().get("succeeded").asInt());
    }

    @Test
    @DisplayName("AC-36: сбой последней записи итога по ответу шлюза — 500, платёж PENDING, счёт OPEN, outbox и аудита нет; сверка закрывает")
    void chargeSettlementRollsBack() {
        Invoice invoice = openInvoice();
        failAuditOf("INVOICE_PAID");

        assertEquals(500, pay(invoice.id(), "pay-1").status());

        String paymentId = onlyPayment(invoice.id()).get("id").asString();
        assertEquals(0, onlyPayment(invoice.id()).get("attempts").asInt());
        assertNothingSettled(invoice, paymentId);
        restoreAudit();
        reconcileSucceeds(CHARGE_LOOKUP, SUCCEEDED_LOOKUP);
        assertEquals("PAID", get("/api/invoices/" + invoice.id()).text("status"));
    }

    @Test
    @DisplayName("AC-36: сбой последней записи итога по вебхуку — 500, событие не сохранено; та же доставка затем APPLIED")
    void webhookSettlementRollsBack() {
        Invoice invoice = openInvoice();
        GATEWAY.script(CHARGE, Reply.json(201, "{\"chargeId\":\"ch_2\",\"status\":\"PENDING\",\"declineCode\":null}"));
        String paymentId = pay(invoice.id(), "pay-1").text("id");
        String body = "{\"eventId\":\"evt_1\",\"type\":\"charge.succeeded\",\"chargeId\":\"ch_9\",\"merchantReference\":\""
                + paymentId + "\",\"occurredAt\":\"2027-03-10T11:59:00Z\"}";
        failAuditOf("INVOICE_PAID");

        assertEquals(500, webhook(body, WebhookSigner.header(T0_SECONDS, body)).status());

        assertNothingSettled(invoice, paymentId);
        assertEquals(0, rows("payment_gateway_events"));
        restoreAudit();
        assertEquals("APPLIED", webhook(body, WebhookSigner.header(T0_SECONDS, body)).text("outcome"));
    }

    @Test
    @DisplayName("AC-36: сбой последней записи итога сверки — 500, платёж PENDING; следующая сверка закрывает")
    void reconciliationSettlementRollsBack() {
        Invoice invoice = openInvoice();
        GATEWAY.script(CHARGE, Reply.json(503, "{}"), Reply.json(503, "{}"), Reply.json(503, "{}"));
        String paymentId = pay(invoice.id(), "pay-1").text("id");
        clock.set(AFTER_THRESHOLD);
        GATEWAY.always(CHARGE_LOOKUP, Reply.json(200, SUCCEEDED_LOOKUP));
        failAuditOf("INVOICE_PAID");

        assertEquals(500, post("/api/payments/reconcile", "").status());

        assertNothingSettled(invoice, paymentId);
        restoreAudit();
        reconcileSucceeds(CHARGE_LOOKUP, SUCCEEDED_LOOKUP);
        assertEquals("SUCCEEDED", get("/api/payments/" + paymentId).text("status"));
    }

    @Test
    @DisplayName("AC-36: сбой записи аудита PAYMENT_REFUNDED — 500, возврат PENDING, refundedAmount прежний; сверка закрывает")
    void refundSettlementRollsBack() {
        Invoice invoice = openInvoice();
        String paymentId = pay(invoice.id(), "pay-1").text("id");
        int outboxRows = rows("outbox_events");
        failAuditOf("PAYMENT_REFUNDED");

        assertEquals(500, refund(paymentId, "ref-1", "30.00").status());

        JsonNode refundRow = get("/api/payments/" + paymentId + "/refunds").json().get(0);
        assertEquals("PENDING", refundRow.get("status").asString());
        assertEquals(List.of("0.00", "SUCCEEDED"), List.of(get("/api/payments/" + paymentId).text("refundedAmount"),
                get("/api/payments/" + paymentId).text("status")));
        assertEquals(outboxRows, rows("outbox_events"));
        assertEquals(List.of("PAYMENT_SUCCEEDED"), auditTypes("PAYMENT", paymentId));
        assertEquals(1, GATEWAY.requests(REFUND).size());
        restoreAudit();
        reconcileSucceeds(REFUND_LOOKUP, "{\"refundId\":\"re_7\",\"status\":\"SUCCEEDED\"}");
        assertEquals("30.00", get("/api/payments/" + paymentId).text("refundedAmount"));
    }
}
