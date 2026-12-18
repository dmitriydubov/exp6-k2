package com.example.billing.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.domain.Invoice;
import com.example.billing.domain.OutboxEvent;
import com.example.billing.domain.Payment;
import com.example.billing.domain.Refund;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("risk-time")
class ClockUsageTest {

    @Test
    @DisplayName("AC-39: createdAt, updatedAt, paidAt, время outbox, аудита и публикации — из бина Clock")
    void timestampsComeFromServiceClock() {
        PaymentTestFixture fx = new PaymentTestFixture();
        Invoice invoice = fx.openInvoice("org-a");
        Instant paymentMoment = Instant.parse("2027-05-02T03:04:05Z");
        fx.setNow(paymentMoment);

        Payment payment = fx.pay(invoice, "pay-1").record();
        Instant refundMoment = Instant.parse("2027-05-03T00:00:00Z");
        fx.setNow(refundMoment);
        Refund refund = fx.refund(payment, "ref-1", "10.00").record();
        Instant publishMoment = Instant.parse("2027-05-04T00:00:00Z");
        fx.setNow(publishMoment);
        fx.relay.publishPending();

        assertEquals(List.of(paymentMoment, paymentMoment), List.of(payment.createdAt(), payment.updatedAt()));
        assertEquals(paymentMoment, fx.invoice(invoice.id()).paidAt());
        assertEquals(List.of(refundMoment, refundMoment), List.of(refund.createdAt(), refund.updatedAt()));
        assertEquals(refundMoment, fx.payment(payment.id()).updatedAt());
        List<Instant> outboxMoments = fx.outboxEvents().stream().map(OutboxEvent::createdAt).toList();
        assertEquals(List.of(paymentMoment, refundMoment), outboxMoments);
        assertEquals(paymentMoment, fx.audit("PAYMENT", payment.id()).get(0).occurredAt());
        assertEquals(refundMoment, fx.audit("PAYMENT", payment.id()).get(1).occurredAt());
        assertEquals(List.of(publishMoment), fx.outbox.publishedAt().values().stream().distinct().toList());
    }

    @Test
    @DisplayName("AC-39: в коде сервиса нет Instant.now() и System.currentTimeMillis()")
    void mainCodeReadsTimeOnlyThroughClock() throws IOException {
        try (Stream<Path> sources = Files.walk(Path.of("src/main/java"))) {
            List<Path> offenders = sources.filter(path -> path.toString().endsWith(".java"))
                    .filter(ClockUsageTest::readsSystemTime)
                    .toList();
            assertTrue(offenders.isEmpty(), offenders.toString());
        }
    }

    private static boolean readsSystemTime(Path source) {
        try {
            String text = Files.readString(source);
            return text.contains("Instant.now(") || text.contains("System.currentTimeMillis(");
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
