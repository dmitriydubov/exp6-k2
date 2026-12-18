package com.example.billing.payment;

import static com.example.billing.support.GatewayStub.CHARGE;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.example.billing.support.GatewayStub.Reply;
import com.example.billing.support.PaymentApiSupport;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@Tag("risk-infra-errors")
class SingleAttemptApiTest extends PaymentApiSupport {

    @DynamicPropertySource
    static void singleAttempt(DynamicPropertyRegistry registry) {
        registerProperties(registry, Map.of("billing.gateway.max-attempts", "1"));
    }

    @Test
    @DisplayName("AC-7, AC-33: max-attempts 1 — один вызов на 503, 202 PENDING с attempts 1")
    void oneCallWithSingleAttempt() {
        GATEWAY.always(CHARGE, Reply.json(503, "{}"));

        Answer answer = pay(openInvoice().id(), "pay-1");

        assertEquals(List.of(202, "PENDING", "1"), List.of(answer.status(), answer.text("status"),
                answer.json().get("attempts").asString()));
        assertEquals(1, GATEWAY.requests(CHARGE).size());
    }
}
