package com.example.billing.application;

import static com.example.billing.application.PaymentTestFixture.T0;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.domain.Invoice;
import com.example.billing.domain.InvoiceStatus;
import com.example.billing.domain.Payment;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("risk-state")
@Tag("risk-contract")
@Tag("risk-race")
class InvoicePaymentGuardTest {

    @Test
    @DisplayName("AC-13: ручные pay и void при платеже PENDING — 409 PAYMENT_IN_PROGRESS с id платежа, счёт не меняется")
    void pendingPaymentBlocksManualPayAndVoid() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice("org-a");
        fx.gateway.alwaysCharge(GatewayReplies.unavailable());
        Payment pending = fx.pay(invoice, "pay-1").record();

        BillingException pay = assertThrows(BillingException.class, () -> fx.billing.invoiceService.pay(invoice.id()));
        BillingException voiding = assertThrows(BillingException.class,
                () -> fx.billing.invoiceService.voidInvoice(invoice.id()));

        for (BillingException refusal : List.of(pay, voiding)) {
            assertEquals(BillingException.Kind.CONFLICT, refusal.kind());
            assertEquals("PAYMENT_IN_PROGRESS", refusal.code());
            assertEquals(pending.id(), refusal.detail());
        }
        assertEquals(InvoiceStatus.OPEN, fx.invoice(invoice.id()).status());
        assertEquals(List.of("INVOICE_ISSUED"), fx.auditTypes("INVOICE", invoice.id()));
    }

    @Test
    @DisplayName("AC-13: без платежа PENDING ручные pay и void работают как раньше, pay не пишет outbox")
    void manualPayAndVoidWithoutPendingPayment() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice failedOnly = fx.openInvoice("org-a");
        fx.gateway.scriptCharges(GatewayReplies.rejected(422));
        fx.pay(failedOnly, "pay-1");
        Invoice untouched = fx.openInvoice("org-b");
        Instant manualMoment = Instant.parse("2027-03-11T09:30:00Z");
        fx.setNow(manualMoment);

        Invoice paid = fx.billing.invoiceService.pay(failedOnly.id());
        Invoice voided = fx.billing.invoiceService.voidInvoice(untouched.id());

        assertEquals(InvoiceStatus.PAID, paid.status());
        assertEquals(manualMoment, paid.paidAt());
        assertEquals(InvoiceStatus.VOID, voided.status());
        assertEquals(List.of("PAYMENT_FAILED"), fx.outboxEvents().stream().map(e -> e.eventType()).toList());
        BillingException again = assertThrows(BillingException.class, () -> fx.billing.invoiceService.pay(failedOnly.id()));
        assertEquals(List.of("INVOICE_NOT_OPEN", "PAID"), List.of(again.code(), again.detail()));
    }

    @Test
    @DisplayName("AC-13: неизвестный и неверный идентификатор счёта у pay — 404 и 400 как раньше")
    void manualPayKeepsLookupContract() {
        PaymentTestFixture fx = new PaymentTestFixture();

        BillingException missing = assertThrows(BillingException.class, () -> fx.billing.invoiceService.pay("nope"));
        BillingException invalid = assertThrows(BillingException.class, () -> fx.billing.invoiceService.voidInvoice("a b"));

        assertEquals(List.of(BillingException.Kind.NOT_FOUND, "nope"), List.of(missing.kind(), missing.detail()));
        assertEquals(List.of(BillingException.Kind.INVALID, "invoiceId"), List.of(invalid.kind(), invalid.detail()));
        assertTrue(fx.outboxEvents().isEmpty());
        assertEquals(T0, fx.billing.clock.instant());
    }
}
