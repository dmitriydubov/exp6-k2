package com.example.billing.adapter.scheduling;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.example.billing.application.GatewayReplies;
import com.example.billing.application.PaymentTestFixture;
import com.example.billing.application.ScriptedGateway;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PaymentJobsTest {

    @Test
    @DisplayName("AC-22: задача сверки вызывает сверку — зависший платёж закрывается")
    void reconciliationJobRunsReconciliation() {
        PaymentTestFixture fx = new PaymentTestFixture();
        fx.gateway.alwaysCharge(GatewayReplies.unavailable());
        Payment pending = fx.pay(fx.openInvoice("org-a"), "pay-1").record();
        fx.gateway.scriptChargeLookups(GatewayReplies.accepted(ScriptedGateway.CHARGED));
        fx.setNow(Instant.parse("2027-03-10T12:15:00Z"));

        new ReconciliationJob(fx.reconciliation).run();

        assertEquals(PaymentStatus.SUCCEEDED, fx.payment(pending.id()).status());
    }

    @Test
    @DisplayName("AC-30: задача публикации передаёт неопубликованные события порту")
    void publishingJobRunsRelay() {
        PaymentTestFixture fx = new PaymentTestFixture();
        fx.succeededPayment("org-a");

        new OutboxPublishingJob(fx.relay).run();

        assertEquals(1, fx.publisher.published().size());
        assertEquals("INVOICE_PAID", fx.publisher.published().get(0).event().eventType());
    }
}
