package com.example.billing.payment;

import static com.example.billing.support.GatewayStub.REFUND;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.support.GatewayStub;
import com.example.billing.support.GatewayStub.Reply;
import com.example.billing.support.StandardPaymentApiSupport;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("risk-money")
@Tag("risk-replay")
@Tag("risk-storage")
@Tag("risk-input-cost")
@Tag("risk-order")
@Tag("risk-race")
@Tag("risk-atomicity")
@Tag("risk-state")
class RefundApiTest extends StandardPaymentApiSupport {

    private Answer succeededPayment() {
        Answer payment = pay(openInvoice().id(), "pay-1");
        assertEquals("SUCCEEDED", payment.text("status"));
        return payment;
    }

    private static void assertRefused(Answer answer, int status, String code, String detail) {
        assertEquals(status, answer.status(), answer.json().toString());
        assertEquals(List.of(code, detail), List.of(answer.text("error"), answer.text("detail")));
    }

    @Test
    @DisplayName("AC-23: возврат 30.00, затем 90.50 — PARTIALLY_REFUNDED и REFUNDED, outbox и аудит PAYMENT_REFUNDED; 0.01 — 422")
    void partialThenFullRefund() {
        Answer payment = succeededPayment();
        String paymentId = payment.text("id");
        String invoiceId = payment.text("invoiceId");

        Answer first = refund(paymentId, "ref-1", "30.00");

        assertEquals(201, first.status());
        String refundId = first.text("id");
        assertEquals(json("{\"id\":\"" + refundId + "\",\"paymentId\":\"" + paymentId + "\",\"amount\":\"30.00\","
                + "\"status\":\"SUCCEEDED\",\"gatewayRefundId\":\"re_1\",\"failureReason\":null,"
                + "\"createdAt\":\"2027-03-10T12:00:00Z\",\"updatedAt\":\"2027-03-10T12:00:00Z\",\"replayed\":false}"),
                first.json());
        GatewayStub.Request request = GATEWAY.requests(REFUND).get(0);
        assertEquals(1, GATEWAY.requests(REFUND).size());
        assertEquals(refundId, request.idempotencyKey());
        assertEquals(json("{\"chargeId\":\"ch_1\",\"merchantReference\":\"" + refundId + "\",\"amount\":\"30.00\"}"),
                json(request.body()));
        Answer partially = get("/api/payments/" + paymentId);
        assertEquals(List.of("30.00", "PARTIALLY_REFUNDED"), List.of(partially.text("refundedAmount"),
                partially.text("status")));
        List<Map<String, Object>> events = outbox(paymentId);
        assertEquals(List.of("PAYMENT", "PAYMENT_REFUNDED"), List.of(events.get(0).get("aggregate_type"),
                events.get(0).get("event_type")));
        assertEquals(json("{\"paymentId\":\"" + paymentId + "\",\"refundId\":\"" + refundId + "\",\"amount\":\"30.00\","
                + "\"refundedTotal\":\"30.00\"}"), json(events.get(0).get("payload")));
        assertEquals(List.of("PAYMENT_SUCCEEDED", "PAYMENT_REFUNDED"), auditTypes("PAYMENT", paymentId));
        assertEquals("PAID", get("/api/invoices/" + invoiceId).text("status"));

        Answer second = refund(paymentId, "ref-2", "90.50");

        assertEquals(201, second.status());
        Answer refunded = get("/api/payments/" + paymentId);
        assertEquals(List.of("120.50", "REFUNDED"), List.of(refunded.text("refundedAmount"), refunded.text("status")));
        assertEquals("120.50", json(outbox(paymentId).get(1).get("payload")).get("refundedTotal").asString());
        assertRefused(refund(paymentId, "ref-3", "0.01"), 422, "PAYMENT_NOT_REFUNDABLE", "REFUNDED");
        assertRefused(pay(invoiceId, "pay-9"), 422, "INVOICE_NOT_OPEN", "PAID");
    }

    @Test
    @DisplayName("AC-24: FAILED, 409, 503 затем успех, всегда 503 — 201 FAILED, 201 FAILED, 201 за два вызова, 202 за три")
    void gatewayAnswersToRefund() {
        String paymentId = succeededPayment().text("id");
        GATEWAY.script(REFUND, Reply.json(201, "{\"refundId\":\"re_2\",\"status\":\"FAILED\"}"), Reply.json(409, "{}"),
                Reply.json(503, "{}"), GatewayStub.REFUNDED);

        Answer failed = refund(paymentId, "ref-1", "30.00");
        Answer rejected = refund(paymentId, "ref-2", "30.00");
        Answer recovered = refund(paymentId, "ref-3", "30.00");
        GATEWAY.always(REFUND, Reply.json(503, "{}"));
        Answer pending = refund(paymentId, "ref-4", "30.00");

        assertEquals(List.of(201, "FAILED", "FAILED", "re_2"), List.of(failed.status(), failed.text("status"),
                failed.text("failureReason"), failed.text("gatewayRefundId")));
        assertEquals(List.of(201, "FAILED", "GATEWAY_REJECTED:409"), List.of(rejected.status(), rejected.text("status"),
                rejected.text("failureReason")));
        assertEquals(List.of(201, "SUCCEEDED"), List.of(recovered.status(), recovered.text("status")));
        assertEquals(List.of(202, "PENDING"), List.of(pending.status(), pending.text("status")));
        List<String> keys = GATEWAY.requests(REFUND).stream().map(GatewayStub.Request::idempotencyKey).toList();
        assertEquals(List.of(failed.text("id"), rejected.text("id"), recovered.text("id"), recovered.text("id"),
                pending.text("id"), pending.text("id"), pending.text("id")), keys);
        Answer payment = get("/api/payments/" + paymentId);
        assertEquals(List.of("30.00", "PARTIALLY_REFUNDED"), List.of(payment.text("refundedAmount"), payment.text("status")));
        assertEquals(1, outbox(paymentId).size());
    }

    @Test
    @DisplayName("AC-25: повтор ref-1 с 30.00 и 30 — 200 replayed без вызова; 31.00 — 409; после REFUNDED — 200")
    void refundReplay() {
        String paymentId = succeededPayment().text("id");
        Answer first = refund(paymentId, "ref-1", "30.00");

        Answer same = refund(paymentId, "ref-1", "30.00");
        Answer unscaled = refund(paymentId, "ref-1", "30");
        Answer conflict = refund(paymentId, "ref-1", "31.00");
        refund(paymentId, "ref-2", "90.50");
        Answer afterFull = refund(paymentId, "ref-1", "30.00");

        for (Answer replay : List.of(same, unscaled, afterFull)) {
            assertEquals(200, replay.status());
            assertEquals(first.text("id"), replay.text("id"));
            assertTrue(replay.json().get("replayed").asBoolean());
        }
        assertRefused(conflict, 409, "IDEMPOTENCY_CONFLICT", "ref-1");
        assertEquals(2, GATEWAY.requests(REFUND).size());
    }

    @Test
    @DisplayName("AC-26: каждый код отказа возврата — 400, 404, 422 статус, 422 остаток; 1E+20000000 быстрее 1 с")
    void refundRefusals() {
        String paymentId = succeededPayment().text("id");
        GATEWAY.script(REFUND, GatewayStub.REFUNDED, Reply.json(503, "{}"), Reply.json(503, "{}"), Reply.json(503, "{}"));

        assertRefused(refund("bad%20id", "ref-1", "1.00"), 400, "VALIDATION", "paymentId");
        assertRefused(refund(paymentId, "bad key", "1.00"), 400, "VALIDATION", "idempotencyKey");
        Answer huge = assertTimeoutPreemptively(Duration.ofSeconds(1), () -> refund(paymentId, "ref-1", "1E+20000000"));
        assertRefused(huge, 400, "VALIDATION", "amount");
        assertRefused(refund(paymentId, "ref-1", "1000000000000.00"), 400, "VALIDATION", "amount");
        assertRefused(refund("unknown-payment", "ref-1", "1E+2147483647"), 400, "VALIDATION", "amount");
        assertRefused(refund(paymentId, "ref-1", "0.00"), 400, "VALIDATION", "amount");
        assertRefused(post("/api/payments/" + paymentId + "/refunds", "{broken"), 400, "VALIDATION", "body");
        assertRefused(refund("unknown-payment", "ref-1", "1.00"), 404, "NOT_FOUND", "unknown-payment");
        assertEquals(201, refund(paymentId, "ref-1", "30.00").status());
        assertEquals(202, refund(paymentId, "ref-2", "50.00").status());
        assertRefused(refund(paymentId, "ref-3", "40.51"), 422, "REFUND_EXCEEDS_PAYMENT", "40.50");
        assertEquals(4, GATEWAY.requests(REFUND).size());
        assertEquals(201, refund(paymentId, "ref-4", "40.50").status());

        GATEWAY.always(com.example.billing.support.GatewayStub.CHARGE, Reply.json(503, "{}"));
        String pendingId = pay(openInvoice().id(), "pay-1").text("id");
        assertRefused(refund(pendingId, "ref-1", "0.01"), 422, "PAYMENT_NOT_REFUNDABLE", "PENDING");
    }

    @Test
    @DisplayName("AC-27: возвраты платежа в порядке создания; без возвратов — []; неизвестный платёж — 404")
    void listsRefunds() {
        String paymentId = succeededPayment().text("id");
        String other = succeededPayment().text("id");
        Answer first = refund(paymentId, "ref-1", "10.00");
        Answer second = refund(paymentId, "ref-2", "20.00");

        Answer list = get("/api/payments/" + paymentId + "/refunds");

        assertEquals(200, list.status());
        assertEquals(List.of(first.text("id"), second.text("id")),
                list.json().valueStream().map(node -> node.get("id").asString()).toList());
        assertTrue(list.json().valueStream().noneMatch(node -> node.get("replayed").asBoolean()));
        assertEquals("20.00", list.json().get(1).get("amount").asString());
        assertEquals(json("[]"), get("/api/payments/" + other + "/refunds").json());
        assertRefused(get("/api/payments/unknown-1/refunds"), 404, "NOT_FOUND", "unknown-1");
        assertRefused(get("/api/payments/bad%20id/refunds"), 400, "VALIDATION", "paymentId");
    }
}
