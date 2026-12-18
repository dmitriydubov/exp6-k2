package com.example.billing.payment;

import static com.example.billing.support.GatewayStub.CHARGE;
import static com.example.billing.support.GatewayStub.CHARGE_LOOKUP;
import static com.example.billing.support.GatewayStub.REFUND;
import static com.example.billing.support.GatewayStub.REFUND_LOOKUP;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.support.GatewayStub;
import com.example.billing.support.GatewayStub.Reply;
import com.example.billing.support.StandardPaymentApiSupport;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.config.IntervalTask;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;

@Tag("risk-time")
@Tag("risk-order")
@Tag("risk-race")
@Tag("risk-storage")
@Tag("risk-atomicity")
@Tag("risk-state")
class ReconciliationApiTest extends StandardPaymentApiSupport {

    @Autowired
    private ScheduledTaskHolder scheduledTasks;

    private static final Instant JUST_BEFORE = Instant.parse("2027-03-10T12:14:59Z");
    private static final Instant AT_CUTOFF = Instant.parse("2027-03-10T12:15:00Z");

    private Answer stuckPayment() {
        GATEWAY.script(CHARGE, Reply.json(503, "{}"), Reply.json(503, "{}"), Reply.json(503, "{}"));
        return pay(openInvoice().id(), "pay-1");
    }

    private Answer reconcile() {
        Answer answer = post("/api/payments/reconcile", "");
        assertEquals(200, answer.status());
        return answer;
    }

    @Test
    @DisplayName("AC-20: до порога — ничего не проверяется; на пороге SUCCEEDED ch_7 — платёж SUCCEEDED, счёт PAID в 12:15:00")
    void succeededLookupAtThreshold() {
        Answer stuck = stuckPayment();
        String paymentId = stuck.text("id");
        clock.set(JUST_BEFORE);

        assertEquals(json("{\"checked\":0,\"succeeded\":0,\"failed\":0,\"stillPending\":0}"), reconcile().json());
        assertTrue(GATEWAY.requests(CHARGE_LOOKUP).isEmpty());
        clock.set(AT_CUTOFF);
        GATEWAY.script(CHARGE_LOOKUP, Reply.json(200, "{\"chargeId\":\"ch_7\",\"status\":\"SUCCEEDED\",\"declineCode\":null}"));

        assertEquals(json("{\"checked\":1,\"succeeded\":1,\"failed\":0,\"stillPending\":0}"), reconcile().json());
        Answer payment = get("/api/payments/" + paymentId);
        assertEquals(List.of("SUCCEEDED", "ch_7"), List.of(payment.text("status"), payment.text("chargeId")));
        Answer invoice = get("/api/invoices/" + stuck.text("invoiceId"));
        assertEquals(List.of("PAID", "2027-03-10T12:15:00Z"), List.of(invoice.text("status"), invoice.text("paidAt")));
        assertEquals("INVOICE_PAID", outbox(stuck.text("invoiceId")).get(0).get("event_type"));
        assertEquals(List.of("PAYMENT_SUCCEEDED"), auditTypes("PAYMENT", paymentId));
        assertEquals("merchantReference=" + paymentId, GATEWAY.requests(CHARGE_LOOKUP).get(0).query());
    }

    @Test
    @DisplayName("AC-20: DECLINED, PENDING, 404, 503, задержка ответа — failed, stillPending, failed NOT_CHARGED, stillPending")
    void otherLookupAnswers() {
        String declined = stuckPayment().text("id");
        String pending = stuckPayment().text("id");
        String missing = stuckPayment().text("id");
        String unavailable = stuckPayment().text("id");
        clock.set(AT_CUTOFF);
        GATEWAY.script(CHARGE_LOOKUP,
                Reply.json(200, "{\"chargeId\":\"ch_6\",\"status\":\"DECLINED\",\"declineCode\":\"expired_card\"}"),
                Reply.json(200, "{\"chargeId\":\"ch_5\",\"status\":\"PENDING\",\"declineCode\":null}"),
                Reply.json(404, "{}"), Reply.json(503, "{}"));

        assertEquals(json("{\"checked\":4,\"succeeded\":0,\"failed\":2,\"stillPending\":2}"), reconcile().json());
        assertEquals("DECLINED:expired_card", get("/api/payments/" + declined).text("failureReason"));
        assertEquals(List.of("PENDING", "PENDING"), List.of(get("/api/payments/" + pending).text("status"),
                get("/api/payments/" + unavailable).text("status")));
        assertEquals(List.of("FAILED", "NOT_CHARGED"), List.of(get("/api/payments/" + missing).text("status"),
                get("/api/payments/" + missing).text("failureReason")));
        assertEquals("PAYMENT_FAILED", outbox(missing).get(0).get("event_type"));
        assertEquals(4, GATEWAY.requests(CHARGE_LOOKUP).size());
        assertEquals(List.of(declined, pending, missing, unavailable), GATEWAY.requests(CHARGE_LOOKUP).stream()
                .map(request -> request.query().substring("merchantReference=".length())).toList());
    }

    @Test
    @DisplayName("AC-21: возврат SUCCEEDED re_7 и платёж PENDING другого счёта — checked 2; FAILED, 404, 503 — по правилам возврата")
    void refundLookups() {
        String paymentId = pay(openInvoice().id(), "pay-1").text("id");
        GATEWAY.always(REFUND, Reply.json(503, "{}"));
        String succeeded = refund(paymentId, "ref-1", "30.00").text("id");
        String failed = refund(paymentId, "ref-2", "10.00").text("id");
        String missing = refund(paymentId, "ref-3", "10.00").text("id");
        String unavailable = refund(paymentId, "ref-4", "10.00").text("id");
        stuckPayment();
        clock.set(AT_CUTOFF);
        GATEWAY.script(REFUND_LOOKUP, Reply.json(200, "{\"refundId\":\"re_7\",\"status\":\"SUCCEEDED\"}"),
                Reply.json(200, "{\"refundId\":\"re_2\",\"status\":\"FAILED\"}"), Reply.json(404, "{}"),
                Reply.json(503, "{}"));

        assertEquals(json("{\"checked\":5,\"succeeded\":1,\"failed\":2,\"stillPending\":2}"), reconcile().json());

        List<String> refunds = get("/api/payments/" + paymentId + "/refunds").json().valueStream()
                .map(node -> node.get("status").asString() + ":" + node.get("gatewayRefundId").asString("null") + ":"
                        + node.get("failureReason").asString("null")).toList();
        assertEquals(List.of("SUCCEEDED:re_7:null", "FAILED:re_2:FAILED", "FAILED:null:NOT_REFUNDED",
                "PENDING:null:null"), refunds);
        Answer payment = get("/api/payments/" + paymentId);
        assertEquals(List.of("30.00", "PARTIALLY_REFUNDED"), List.of(payment.text("refundedAmount"), payment.text("status")));
        assertEquals("PAYMENT_REFUNDED", outbox(paymentId).get(0).get("event_type"));
        assertEquals(List.of(succeeded, failed, missing, unavailable), GATEWAY.requests(REFUND_LOOKUP).stream()
                .map(request -> request.query().substring("merchantReference=".length())).toList());
    }

    @Test
    @DisplayName("AC-30: строка INVOICE_PAID публикуется фоновой задачей не позже чем через 5 с")
    void outboxIsPublishedInBackground() {
        String invoiceId = pay(openInvoice().id(), "pay-1").text("invoiceId");

        await().atMost(Duration.ofSeconds(5)).until(() -> outbox(invoiceId).get(0).get("published_at") != null);

        assertNotNull(outbox(invoiceId).get(0).get("published_at"));
    }

    @Test
    @DisplayName("AC-22: при reconcile-interval PT1H задача сверки ждёт час до первого прогона, фоновых запросов статуса нет")
    void hourlyReconciliationDoesNotRunEarly() {
        stuckPayment();
        clock.set(Instant.parse("2027-03-10T13:00:00Z"));
        GATEWAY.always(CHARGE_LOOKUP, GatewayStub.CHARGED);

        ScheduledTask job = scheduledTasks.getScheduledTasks().stream()
                .filter(task -> task.toString().contains("ReconciliationJob"))
                .findAny().orElseThrow();
        IntervalTask interval = (IntervalTask) job.getTask();

        assertEquals(List.of(Duration.ofHours(1), Duration.ofHours(1)),
                List.of(interval.getInitialDelayDuration(), interval.getIntervalDuration()));
        assertTrue(job.nextExecution().isAfter(Instant.now().plus(Duration.ofMinutes(50))));
        await().during(Duration.ofMillis(1500)).atMost(Duration.ofSeconds(3))
                .until(() -> GATEWAY.requests(CHARGE_LOOKUP).isEmpty());
    }
}
