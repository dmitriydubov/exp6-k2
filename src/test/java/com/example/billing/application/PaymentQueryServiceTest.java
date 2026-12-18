package com.example.billing.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.domain.Invoice;
import com.example.billing.domain.Payment;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("risk-order")
class PaymentQueryServiceTest {

    @Test
    @DisplayName("AC-12: платёж по id; платежи счёта в порядке создания; счёт без платежей — пусто; неизвестные — 404, неверные — 400")
    void readsPaymentsOfInvoice() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice("org-a");
        Invoice empty = fx.openInvoice("org-b");
        fx.gateway.scriptCharges(GatewayReplies.rejected(422));
        Payment failed = fx.pay(invoice, "pay-1").record();
        Payment succeeded = fx.pay(invoice, "pay-2").record();

        assertEquals(succeeded, fx.queries.getPayment(succeeded.id()));
        assertEquals(List.of(failed, succeeded), fx.queries.listByInvoice(invoice.id()));
        assertTrue(fx.queries.listByInvoice(empty.id()).isEmpty());
        assertEquals(List.of(BillingException.Kind.NOT_FOUND, "nope"), refusal(() -> fx.queries.getPayment("nope")));
        assertEquals(List.of(BillingException.Kind.NOT_FOUND, "nope"), refusal(() -> fx.queries.listByInvoice("nope")));
        assertEquals(List.of(BillingException.Kind.INVALID, "paymentId"), refusal(() -> fx.queries.getPayment("bad id")));
        assertEquals(List.of(BillingException.Kind.INVALID, "invoiceId"),
                refusal(() -> fx.queries.listByInvoice("bad id")));
    }

    private static List<Object> refusal(org.junit.jupiter.api.function.Executable call) {
        BillingException refused = assertThrows(BillingException.class, call);
        return List.of(refused.kind(), refused.detail());
    }
}
