package com.example.billing.payment;

import static com.example.billing.application.WebhookSigner.T0_SECONDS;
import static com.example.billing.support.GatewayStub.CHARGE;
import static com.example.billing.support.GatewayStub.CHARGE_LOOKUP;
import static com.example.billing.support.GatewayStub.REFUND;
import static com.example.billing.support.GatewayStub.REFUND_LOOKUP;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.application.WebhookSigner;
import com.example.billing.support.GatewayStub;
import com.example.billing.support.GatewayStub.Reply;
import com.example.billing.support.PaymentApiSupport;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@Tag("risk-infra-errors")
@Tag("risk-time")
class GatewayTimeoutApiTest extends PaymentApiSupport {

    @DynamicPropertySource
    static void shortTimeouts(DynamicPropertyRegistry registry) {
        registerProperties(registry, Map.of("billing.gateway.read-timeout", "PT0.3S",
                "billing.gateway.signature-tolerance", "PT1M"));
    }

    @Test
    @DisplayName("AC-6: первый ответ задержан дольше read-timeout, второй 201 — два вызова с одним ключом и телом, attempts 2")
    void timedOutCallIsRepeated() {
        GATEWAY.script(CHARGE, GatewayStub.CHARGED.delayedBy(Duration.ofSeconds(1)), GatewayStub.CHARGED);

        Answer answer = pay(openInvoice().id(), "pay-1");

        assertEquals(List.of(201, "SUCCEEDED", "2"), List.of(answer.status(), answer.text("status"),
                answer.json().get("attempts").asString()));
        List<GatewayStub.Request> charges = GATEWAY.requests(CHARGE);
        assertEquals(2, charges.size());
        assertEquals(charges.get(0).idempotencyKey(), charges.get(1).idempotencyKey());
        assertEquals(charges.get(0).body(), charges.get(1).body());
    }

    @Test
    @DisplayName("AC-33: read-timeout PT0.3S — задержка заглушки 1 с даёт временную ошибку примерно через 0,3 с")
    void readTimeoutComesFromSettings() {
        GATEWAY.script(CHARGE, GatewayStub.CHARGED.delayedBy(Duration.ofSeconds(1)), GatewayStub.CHARGED);
        String invoiceId = openInvoice().id();

        long started = System.nanoTime();
        Answer answer = pay(invoiceId, "pay-1");
        Duration elapsed = Duration.ofNanos(System.nanoTime() - started);

        assertEquals("SUCCEEDED", answer.text("status"));
        assertTrue(elapsed.compareTo(Duration.ofMillis(250)) > 0 && elapsed.compareTo(Duration.ofMillis(900)) < 0,
                elapsed.toString());
    }

    @Test
    @DisplayName("AC-20, AC-21: ответ на запрос статуса задержан дольше read-timeout — stillPending, один вызов за прогон, без изменений")
    void delayedStatusAnswersLeaveRecordsPending() {
        GATEWAY.script(CHARGE, Reply.json(503, "{}"), Reply.json(503, "{}"), Reply.json(503, "{}"));
        String paymentId = pay(openInvoice().id(), "pay-1").text("id");
        String paidId = pay(openInvoice().id(), "pay-1").text("id");
        GATEWAY.always(REFUND, Reply.json(503, "{}"));
        String refundId = refund(paidId, "ref-1", "10.00").text("id");
        clock.set(Instant.parse("2027-03-10T12:15:00Z"));
        GATEWAY.always(CHARGE_LOOKUP, GatewayStub.CHARGED.delayedBy(Duration.ofSeconds(1)));
        GATEWAY.always(REFUND_LOOKUP, GatewayStub.REFUNDED.delayedBy(Duration.ofSeconds(1)));

        Answer report = post("/api/payments/reconcile", "");

        assertEquals(json("{\"checked\":2,\"succeeded\":0,\"failed\":0,\"stillPending\":2}"), report.json());
        assertEquals(List.of(1, 1), List.of(GATEWAY.requests(CHARGE_LOOKUP).size(), GATEWAY.requests(REFUND_LOOKUP).size()));
        assertEquals("PENDING", get("/api/payments/" + paymentId).text("status"));
        assertEquals("PENDING", get("/api/payments/" + paidId + "/refunds").json().get(0).get("status").asString());
        assertEquals(refundId, get("/api/payments/" + paidId + "/refunds").json().get(0).get("id").asString());
    }

    @Test
    @DisplayName("AC-33: signature-tolerance PT1M — t = T0 − 61 с отвергается как STALE_SIGNATURE, T0 − 59 с принимается")
    void signatureToleranceComesFromSettings() {
        String body = "{\"eventId\":\"evt_1\",\"type\":\"charge.succeeded\",\"chargeId\":\"ch_1\","
                + "\"merchantReference\":\"unknown-1\",\"occurredAt\":\"2027-03-10T11:59:00Z\"}";

        Answer stale = webhook(body, WebhookSigner.header(T0_SECONDS - 61, body));
        Answer fresh = webhook(body, WebhookSigner.header(T0_SECONDS - 59, body));

        assertEquals(List.of(401, "STALE_SIGNATURE", "t"), List.of(stale.status(), stale.text("error"), stale.text("detail")));
        assertEquals(List.of(200, "UNKNOWN_PAYMENT"), List.of(fresh.status(), fresh.text("outcome")));
    }
}
