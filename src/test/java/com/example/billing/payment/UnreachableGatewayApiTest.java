package com.example.billing.payment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.example.billing.support.GatewayStub;
import com.example.billing.support.PaymentApiSupport;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@Tag("risk-infra-errors")
class UnreachableGatewayApiTest extends PaymentApiSupport {

    @DynamicPropertySource
    static void closedPort(DynamicPropertyRegistry registry) {
        registerProperties(registry, Map.of("billing.gateway.base-url", GatewayStub.closedPortUrl()));
    }

    @Test
    @DisplayName("AC-7: адрес шлюза — закрытый порт: три попытки соединения, 202 PENDING без chargeId, attempts 3, счёт OPEN")
    void closedPortLeavesPaymentPending() {
        Invoice invoice = openInvoice();

        Answer answer = pay(invoice.id(), "pay-1");

        assertEquals(List.of(202, "PENDING", "3"), List.of(answer.status(), answer.text("status"),
                answer.json().get("attempts").asString()));
        assertNull(answer.text("chargeId"));
        assertNull(answer.text("failureReason"));
        assertEquals(3, gatewayCalls.calls().stream().filter(call -> "charge".equals(call.operation())).count());
        assertEquals("OPEN", get("/api/invoices/" + invoice.id()).text("status"));
        assertEquals(0, rows("outbox_events"));
    }
}
