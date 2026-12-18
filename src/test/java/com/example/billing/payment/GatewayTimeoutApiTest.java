package com.example.billing.payment;

import static com.example.billing.application.WebhookSigner.T0_SECONDS;
import static com.example.billing.support.GatewayStub.CHARGE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.application.WebhookSigner;
import com.example.billing.support.GatewayStub;
import com.example.billing.support.PaymentApiSupport;
import java.time.Duration;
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
