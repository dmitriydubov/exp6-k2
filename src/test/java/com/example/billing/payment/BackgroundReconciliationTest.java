package com.example.billing.payment;

import static com.example.billing.support.GatewayStub.CHARGE;
import static com.example.billing.support.GatewayStub.CHARGE_LOOKUP;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.example.billing.support.GatewayStub.Reply;
import com.example.billing.support.PaymentApiSupport;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@Tag("risk-time")
@Tag("risk-race")
class BackgroundReconciliationTest extends PaymentApiSupport {

    @DynamicPropertySource
    static void frequentReconciliation(DynamicPropertyRegistry registry) {
        registerProperties(registry, Map.of("billing.payments.reconcile-interval", "PT0.2S",
                "billing.payments.stuck-after", "PT1M"));
    }

    @Test
    @DisplayName("AC-22: фоновая сверка раз в PT0.2S закрывает зависший платёж без вызова /reconcile не позже чем через 5 с")
    void backgroundJobClosesStuckPayment() {
        GATEWAY.always(CHARGE, Reply.json(503, "{}"));
        Answer stuck = pay(openInvoice().id(), "pay-1");
        assertEquals("PENDING", stuck.text("status"));
        GATEWAY.always(CHARGE_LOOKUP, Reply.json(200, "{\"chargeId\":\"ch_7\",\"status\":\"SUCCEEDED\",\"declineCode\":null}"));

        clock.set(T0.plus(Duration.ofMinutes(2)));

        await().atMost(Duration.ofSeconds(5)).until(() -> "SUCCEEDED".equals(get("/api/payments/" + stuck.text("id"))
                .text("status")));
        assertEquals("PAID", get("/api/invoices/" + stuck.text("invoiceId")).text("status"));
    }
}
