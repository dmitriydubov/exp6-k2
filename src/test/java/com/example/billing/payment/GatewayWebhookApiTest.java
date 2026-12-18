package com.example.billing.payment;

import static com.example.billing.application.WebhookSigner.T0_SECONDS;
import static com.example.billing.support.GatewayStub.CHARGE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.application.PaymentTestFixture;
import com.example.billing.application.WebhookSigner;
import com.example.billing.support.GatewayStub.Reply;
import com.example.billing.support.StandardPaymentApiSupport;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("risk-replay")
@Tag("risk-input-cost")
@Tag("risk-storage")
@Tag("risk-time")
@Tag("risk-atomicity")
@Tag("risk-state")
class GatewayWebhookApiTest extends StandardPaymentApiSupport {

    private static final int WEBHOOK_BODY_LIMIT = 64 * 1024;

    private String pendingPayment(Invoice invoice) {
        GATEWAY.script(CHARGE, Reply.json(201, "{\"chargeId\":\"ch_2\",\"status\":\"PENDING\",\"declineCode\":null}"));
        return pay(invoice.id(), "pay-1").text("id");
    }

    private static String event(String eventId, String type, String reference, String declineCode) {
        return "{\"eventId\":\"" + eventId + "\",\"type\":\"" + type + "\",\"chargeId\":\"ch_9\",\"merchantReference\":\""
                + reference + "\",\"occurredAt\":\"2027-03-10T11:59:00Z\",\"declineCode\":" + declineCode + "}";
    }

    private Answer signed(String body) {
        return webhook(body, WebhookSigner.header(T0_SECONDS, body));
    }

    private static void assertRefused(Answer answer, int status, String code, String detail) {
        assertEquals(status, answer.status(), answer.json().toString());
        assertEquals(List.of(code, detail), List.of(answer.text("error"), answer.text("detail")));
        assertEquals(2, answer.json().size());
    }

    @Test
    @DisplayName("AC-17: charge.succeeded — 200 APPLIED, платёж SUCCEEDED с chargeId события, счёт PAID в момент события")
    void succeededEventPaysInvoice() {
        Invoice invoice = openInvoice();
        String paymentId = pendingPayment(invoice);

        Answer answer = signed(event("evt_1", "charge.succeeded", paymentId, "null"));

        assertEquals(200, answer.status());
        assertEquals(json("{\"eventId\":\"evt_1\",\"outcome\":\"APPLIED\"}"), answer.json());
        Answer payment = get("/api/payments/" + paymentId);
        assertEquals(List.of("SUCCEEDED", "ch_9", "2027-03-10T12:00:00Z"), List.of(payment.text("status"),
                payment.text("chargeId"), payment.text("updatedAt")));
        Answer paidInvoice = get("/api/invoices/" + invoice.id());
        assertEquals(List.of("PAID", "2027-03-10T11:59:00Z"), List.of(paidInvoice.text("status"), paidInvoice.text("paidAt")));
        assertEquals("2027-03-10T11:59:00Z", json(outbox(invoice.id()).get(0).get("payload")).get("paidAt").asString());
        assertEquals(List.of("PAYMENT_SUCCEEDED"), auditTypes("PAYMENT", paymentId));
        assertEquals(List.of("INVOICE_ISSUED", "INVOICE_PAID"), auditTypes("INVOICE", invoice.id()));
    }

    @Test
    @DisplayName("AC-17: charge.declined — APPLIED, платёж FAILED DECLINED:card_declined, счёт OPEN, outbox PAYMENT_FAILED")
    void declinedEventFailsPayment() {
        Invoice invoice = openInvoice();
        String paymentId = pendingPayment(invoice);

        Answer answer = signed(event("evt_1", "charge.declined", paymentId, "\"card_declined\""));

        assertEquals("APPLIED", answer.text("outcome"));
        Answer payment = get("/api/payments/" + paymentId);
        assertEquals(List.of("FAILED", "DECLINED:card_declined", "ch_9"), List.of(payment.text("status"),
                payment.text("failureReason"), payment.text("chargeId")));
        assertEquals("OPEN", get("/api/invoices/" + invoice.id()).text("status"));
        assertEquals("PAYMENT_FAILED", outbox(paymentId).get(0).get("event_type"));
    }

    @Test
    @DisplayName("AC-18: повтор — DUPLICATE; неизвестный платёж — UNKNOWN_PAYMENT, затем DUPLICATE; закрытый — ALREADY_FINAL, затем DUPLICATE")
    void repeatedUnknownAndFinalEvents() {
        Invoice invoice = openInvoice();
        String paymentId = pendingPayment(invoice);
        String first = event("evt_1", "charge.succeeded", paymentId, "null");
        signed(first);
        int outboxRows = rows("outbox_events");
        int auditRows = rows("audit_events");

        assertEquals("DUPLICATE", signed(first).text("outcome"));
        String unknown = event("evt_2", "charge.succeeded", "unknown-1", "null");
        assertEquals(json("{\"eventId\":\"evt_2\",\"outcome\":\"UNKNOWN_PAYMENT\"}"), signed(unknown).json());
        assertEquals("DUPLICATE", signed(unknown).text("outcome"));
        String late = event("evt_3", "charge.declined", paymentId, "\"late\"");
        assertEquals("ALREADY_FINAL", signed(late).text("outcome"));
        assertEquals("DUPLICATE", signed(late).text("outcome"));

        assertEquals("SUCCEEDED", get("/api/payments/" + paymentId).text("status"));
        assertEquals(outboxRows, rows("outbox_events"));
        assertEquals(auditRows, rows("audit_events"));
        assertEquals(3, rows("payment_gateway_events"));
    }

    @Test
    @DisplayName("AC-14: заголовок неверного формата, устаревший t, чужая подпись — 401; после 401 ничего не сохранено")
    void signatureRefusals() {
        Invoice invoice = openInvoice();
        String paymentId = pendingPayment(invoice);
        String body = event("evt_1", "charge.succeeded", paymentId, "null");
        String hex = WebhookSigner.hex(PaymentTestFixture.SECRET, T0_SECONDS, body.getBytes(StandardCharsets.UTF_8));

        for (String header : java.util.Arrays.asList(null, "garbage", "t=abc,v1=" + hex, "v1=" + hex + ",t=" + T0_SECONDS,
                "t=" + T0_SECONDS, "t=" + T0_SECONDS + ",v1=", "t=" + T0_SECONDS + ", v1=" + hex)) {
            assertRefused(webhook(body, header), 401, "INVALID_SIGNATURE", "Gateway-Signature");
        }
        for (long t : new long[] {1_804_679_699L, 1_804_680_301L, 999_999_999_999_999_999L}) {
            assertRefused(webhook(body, WebhookSigner.header(t, body)), 401, "STALE_SIGNATURE", "t");
        }
        assertRefused(webhook(body, "t=1804679000,v1=" + hex), 401, "STALE_SIGNATURE", "t");
        assertRefused(webhook(body, WebhookSigner.header("another-secret", T0_SECONDS,
                body.getBytes(StandardCharsets.UTF_8))), 401, "INVALID_SIGNATURE", "v1");
        assertRefused(webhook(body.replace("ch_9", "ch_8"), "t=" + T0_SECONDS + ",v1=" + hex), 401, "INVALID_SIGNATURE", "v1");
        assertRefused(webhook(body, "t=" + T0_SECONDS + ",v1=" + hex.toUpperCase(Locale.ROOT)), 401, "INVALID_SIGNATURE", "v1");
        assertRefused(webhook("not json", null), 401, "INVALID_SIGNATURE", "Gateway-Signature");
        String longHeader = "t=" + "1".repeat(3998);
        Answer slow = assertTimeoutPreemptively(Duration.ofSeconds(1), () -> webhook(body, longHeader));
        assertRefused(slow, 401, "INVALID_SIGNATURE", "Gateway-Signature");

        assertEquals(0, rows("payment_gateway_events"));
        assertEquals("PENDING", get("/api/payments/" + paymentId).text("status"));
        assertEquals("APPLIED", webhook(body, "t=" + T0_SECONDS + ",v1=" + hex).text("outcome"));
    }

    @Test
    @DisplayName("Предел тела вебхука 64 KiB: ровно 64 KiB с верной подписью доходит до разбора — 400 body; "
            + "64 KiB + 1 — 413 PAYLOAD_TOO_LARGE раньше проверки подписи, с Content-Length и без; ничего не сохранено")
    void bodyAboveLimitIsRefusedBeforeSignature() {
        Invoice invoice = openInvoice();
        String paymentId = pendingPayment(invoice);
        String atLimit = "x".repeat(WEBHOOK_BODY_LIMIT);
        String aboveLimit = atLimit + "x";

        assertRefused(signed(atLimit), 400, "VALIDATION", "body");
        assertRefused(webhookStreamed(atLimit, WebhookSigner.header(T0_SECONDS, atLimit)), 400, "VALIDATION", "body");
        assertRefused(signed(aboveLimit), 413, "PAYLOAD_TOO_LARGE", "body");
        assertRefused(webhook(aboveLimit, null), 413, "PAYLOAD_TOO_LARGE", "body");
        assertRefused(webhookStreamed(aboveLimit, WebhookSigner.header(T0_SECONDS, aboveLimit)),
                413, "PAYLOAD_TOO_LARGE", "body");

        assertEquals(0, rows("payment_gateway_events"));
        assertEquals("PENDING", get("/api/payments/" + paymentId).text("status"));
    }

    @Test
    @DisplayName("AC-14: t на границах окна PT5M с верной подписью — обработано")
    void windowBoundariesAreAccepted() {
        String paymentId = pendingPayment(openInvoice());
        String early = event("evt_1", "charge.declined", paymentId, "null");
        String late = event("evt_2", "charge.succeeded", "unknown-1", "null");

        assertEquals("APPLIED", webhook(early, WebhookSigner.header(1_804_679_700L, early)).text("outcome"));
        assertEquals("UNKNOWN_PAYMENT", webhook(late, WebhookSigner.header(1_804_680_300L, late)).text("outcome"));
        assertEquals("DECLINED:", get("/api/payments/" + paymentId).text("failureReason"));
    }

    @Test
    @DisplayName("AC-15: тело с пробелами и другим порядком ключей, подписанное как есть, — APPLIED; подпись сжатого вида — 401 v1")
    void signatureCoversRawBytes() {
        String paymentId = pendingPayment(openInvoice());
        String compact = event("evt_1", "charge.succeeded", paymentId, "null");
        String spaced = "{\n  \"type\" : \"charge.succeeded\",\n  \"eventId\" : \"evt_1\", \"merchantReference\" : \""
                + paymentId + "\",\n  \"chargeId\" : \"ch_9\", \"occurredAt\" : \"2027-03-10T11:59:00Z\"\n}";

        assertRefused(webhook(spaced, WebhookSigner.header(T0_SECONDS, compact)), 401, "INVALID_SIGNATURE", "v1");
        Answer answer = webhook(spaced, WebhookSigner.header(T0_SECONDS, spaced));

        assertEquals(json("{\"eventId\":\"evt_1\",\"outcome\":\"APPLIED\"}"), answer.json());
    }

    @Test
    @DisplayName("AC-16: нечитаемое тело и неверные поля — 400 с именем поля или body; событие не сохранено")
    void bodyValidation() {
        String paymentId = pendingPayment(openInvoice());

        assertRefused(signed("not json"), 400, "VALIDATION", "body");
        assertRefused(signed("[]"), 400, "VALIDATION", "body");
        assertRefused(signed(""), 400, "VALIDATION", "body");
        assertRefused(signed("{\"type\":\"charge.succeeded\"}"), 400, "VALIDATION", "eventId");
        assertRefused(signed("{\"eventId\":\"evt_1\",\"type\":\"\"}"), 400, "VALIDATION", "type");
        assertRefused(signed("{\"eventId\":\"evt_1\",\"type\":\"charge.succeeded\",\"merchantReference\":\"x\"}"),
                400, "VALIDATION", "chargeId");
        assertRefused(signed("{\"eventId\":\"evt_1\",\"type\":\"charge.succeeded\",\"chargeId\":\"ch_1\"}"),
                400, "VALIDATION", "merchantReference");
        assertRefused(signed("{\"eventId\":\"evt_1\",\"type\":\"charge.succeeded\",\"chargeId\":\"ch_1\","
                + "\"merchantReference\":\"x\"}"), 400, "VALIDATION", "occurredAt");
        assertRefused(signed(event("evt_1", "charge.refunded", paymentId, "null")), 400, "VALIDATION", "type");
        assertRefused(signed(event("evt_1", "charge.succeeded", paymentId, "null").replace("2027-03-10T11:59:00Z",
                "2027-03-10")), 400, "VALIDATION", "occurredAt");
        assertRefused(signed(event("evt_1", "charge.succeeded", paymentId, "null").replace("2027-03-10T11:59:00Z",
                "9".repeat(10_000))), 400, "VALIDATION", "occurredAt");
        assertRefused(signed(event("e".repeat(201), "charge.succeeded", paymentId, "null")), 400, "VALIDATION", "eventId");
        assertEquals(0, rows("payment_gateway_events"));

        String withoutDecline = "{\"eventId\":\"evt_1\",\"type\":\"charge.declined\",\"chargeId\":\"ch_1\","
                + "\"merchantReference\":\"" + paymentId + "\",\"occurredAt\":\"2027-03-10T11:59:00Z\"}";
        assertEquals("APPLIED", signed(withoutDecline).text("outcome"));
        assertTrue(rows("payment_gateway_events") == 1);
    }
}
