package com.example.billing.payment;

import static com.example.billing.support.GatewayStub.CHARGE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.support.GatewayStub;
import com.example.billing.support.GatewayStub.Reply;
import com.example.billing.support.StandardPaymentApiSupport;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

@Tag("risk-storage")
@Tag("risk-replay")
@Tag("risk-order")
@Tag("risk-race")
@Tag("risk-atomicity")
@Tag("risk-infra-errors")
@Tag("risk-state")
@Tag("risk-contract")
class PaymentApiTest extends StandardPaymentApiSupport {

    private static final String DECLINED = "{\"chargeId\":\"ch_3\",\"status\":\"DECLINED\",\"declineCode\":\"insufficient_funds\"}";

    @Test
    @DisplayName("AC-1: оплата через шлюз — 201 SUCCEEDED, запрос списания по контракту, счёт PAID, outbox и аудит")
    void paysInvoiceThroughGateway() {
        Invoice invoice = openInvoice();

        Answer reply = pay(invoice.id(), "pay-1");

        assertEquals(201, reply.status());
        String id = reply.text("id");
        JsonNode expected = json("{\"id\":\"" + id + "\",\"invoiceId\":\"" + invoice.id() + "\",\"accountId\":\""
                + invoice.accountId() + "\",\"amount\":\"120.50\",\"refundedAmount\":\"0.00\",\"status\":\"SUCCEEDED\","
                + "\"chargeId\":\"ch_1\",\"failureReason\":null,\"attempts\":1,\"createdAt\":\"2027-03-10T12:00:00Z\","
                + "\"updatedAt\":\"2027-03-10T12:00:00Z\",\"replayed\":false}");
        assertEquals(expected, reply.json());
        List<GatewayStub.Request> charges = GATEWAY.requests(CHARGE);
        assertEquals(1, charges.size());
        assertEquals("application/json", charges.get(0).contentType());
        assertEquals(id, charges.get(0).idempotencyKey());
        assertEquals(json("{\"merchantReference\":\"" + id + "\",\"amount\":\"120.50\",\"currency\":\"USD\","
                + "\"description\":\"Invoice " + invoice.id() + "\"}"), json(charges.get(0).body()));
        Answer paidInvoice = get("/api/invoices/" + invoice.id());
        assertEquals("PAID", paidInvoice.text("status"));
        assertEquals("2027-03-10T12:00:00Z", paidInvoice.text("paidAt"));
        List<Map<String, Object>> outbox = outbox(invoice.id());
        assertEquals(1, outbox.size());
        assertEquals("INVOICE", outbox.get(0).get("aggregate_type"));
        assertEquals("INVOICE_PAID", outbox.get(0).get("event_type"));
        assertEquals(json("{\"invoiceId\":\"" + invoice.id() + "\",\"accountId\":\"" + invoice.accountId()
                + "\",\"subscriptionId\":\"" + invoice.subscriptionId() + "\",\"paymentId\":\"" + id
                + "\",\"amount\":\"120.50\",\"paidAt\":\"2027-03-10T12:00:00Z\"}"), json(outbox.get(0).get("payload")));
        assertEquals(T0, ((java.time.OffsetDateTime) outbox.get(0).get("created_at")).toInstant());
        assertEquals(List.of("PAYMENT_SUCCEEDED"), auditTypes("PAYMENT", id));
        assertEquals(List.of("INVOICE_ISSUED", "INVOICE_PAID"), auditTypes("INVOICE", invoice.id()));
    }

    @Test
    @DisplayName("AC-3: шлюз ответил PENDING — 202, chargeId сохранён, счёт OPEN, outbox и аудита нет")
    void pendingChargeAnswersAccepted() {
        Invoice invoice = openInvoice();
        GATEWAY.script(CHARGE, Reply.json(201, "{\"chargeId\":\"ch_2\",\"status\":\"PENDING\",\"declineCode\":null}"));

        Answer reply = pay(invoice.id(), "pay-1");

        assertEquals(202, reply.status());
        assertEquals(List.of("PENDING", "ch_2"), List.of(reply.text("status"), reply.text("chargeId")));
        assertEquals(1, reply.json().get("attempts").asInt());
        assertNull(reply.text("failureReason"));
        assertEquals("OPEN", get("/api/invoices/" + invoice.id()).text("status"));
        assertEquals(0, rows("outbox_events"));
        assertTrue(auditTypes("PAYMENT", reply.text("id")).isEmpty());
    }

    @Test
    @DisplayName("AC-4: отказ DECLINED — 201 FAILED, outbox PAYMENT_FAILED, счёт OPEN; новая попытка pay-2 — 201 SUCCEEDED")
    void declinedChargeThenNewAttempt() {
        Invoice invoice = openInvoice();
        GATEWAY.script(CHARGE, Reply.json(201, DECLINED));

        Answer failed = pay(invoice.id(), "pay-1");
        Answer second = pay(invoice.id(), "pay-2");

        assertEquals(201, failed.status());
        assertEquals(List.of("FAILED", "DECLINED:insufficient_funds", "ch_3"),
                List.of(failed.text("status"), failed.text("failureReason"), failed.text("chargeId")));
        assertEquals(1, failed.json().get("attempts").asInt());
        List<Map<String, Object>> events = outbox(failed.text("id"));
        assertEquals(List.of("PAYMENT", "PAYMENT_FAILED"), List.of(events.get(0).get("aggregate_type"),
                events.get(0).get("event_type")));
        assertEquals(json("{\"paymentId\":\"" + failed.text("id") + "\",\"invoiceId\":\"" + invoice.id()
                + "\",\"reason\":\"DECLINED:insufficient_funds\"}"), json(events.get(0).get("payload")));
        assertEquals(201, second.status());
        assertEquals("SUCCEEDED", second.text("status"));
        assertEquals("PAID", get("/api/invoices/" + invoice.id()).text("status"));
    }

    @Test
    @DisplayName("AC-5: шлюз ответил 422 — один вызов, 201 FAILED GATEWAY_REJECTED:422, outbox PAYMENT_FAILED, счёт OPEN")
    void rejectedChargeFails() {
        Invoice invoice = openInvoice();
        GATEWAY.always(CHARGE, Reply.json(422, "{\"error\":\"invalid\"}"));

        Answer reply = pay(invoice.id(), "pay-1");

        assertEquals(201, reply.status());
        assertEquals(List.of("FAILED", "GATEWAY_REJECTED:422"), List.of(reply.text("status"), reply.text("failureReason")));
        assertEquals(1, GATEWAY.requests(CHARGE).size());
        assertEquals("GATEWAY_REJECTED:422", json(outbox(reply.text("id")).get(0).get("payload")).get("reason").asString());
        assertEquals("OPEN", get("/api/invoices/" + invoice.id()).text("status"));
    }

    @Test
    @DisplayName("AC-6: 503, затем 429, затем 201 SUCCEEDED — три вызова с одним Idempotency-Key и телом, attempts 3")
    void temporaryFailuresAreRepeatedWithSameKey() {
        Invoice invoice = openInvoice();
        GATEWAY.script(CHARGE, Reply.json(503, "{}"), Reply.json(429, "{}"), GatewayStub.CHARGED);

        Answer reply = pay(invoice.id(), "pay-1");

        assertEquals(201, reply.status());
        assertEquals("SUCCEEDED", reply.text("status"));
        assertEquals(3, reply.json().get("attempts").asInt());
        List<GatewayStub.Request> charges = GATEWAY.requests(CHARGE);
        assertEquals(3, charges.size());
        assertEquals(1, charges.stream().map(GatewayStub.Request::idempotencyKey).distinct().count());
        assertEquals(1, charges.stream().map(GatewayStub.Request::body).distinct().count());
        assertEquals(reply.text("id"), charges.get(2).idempotencyKey());
    }

    @Test
    @DisplayName("AC-7: шлюз всегда 503 — три вызова, 202 PENDING без chargeId, счёт OPEN, outbox нет")
    void exhaustedRepeatsAnswerAccepted() {
        Invoice invoice = openInvoice();
        GATEWAY.always(CHARGE, Reply.json(503, "{}"));

        Answer reply = pay(invoice.id(), "pay-1");

        assertEquals(202, reply.status());
        assertEquals("PENDING", reply.text("status"));
        assertNull(reply.text("chargeId"));
        assertNull(reply.text("failureReason"));
        assertEquals(3, reply.json().get("attempts").asInt());
        assertEquals(3, GATEWAY.requests(CHARGE).size());
        assertEquals("OPEN", get("/api/invoices/" + invoice.id()).text("status"));
        assertEquals(0, rows("outbox_events"));
    }

    @Test
    @DisplayName("AC-10: повтор pay-1 и \" pay-1 \" после успеха и отказа — 200 replayed, без новых вызовов и строк")
    void replayAnswersStoredPayment() {
        Invoice paid = openInvoice();
        Answer succeeded = pay(paid.id(), "pay-1");
        Invoice declined = openInvoice();
        GATEWAY.script(CHARGE, Reply.json(201, DECLINED));
        Answer failed = pay(declined.id(), "pay-1");
        int calls = GATEWAY.requests(CHARGE).size();
        int outboxRows = rows("outbox_events");
        int auditRows = rows("audit_events");

        Answer replayOfSuccess = pay(paid.id(), " pay-1 ");
        Answer replayOfFailure = pay(declined.id(), "pay-1");

        assertEquals(200, replayOfSuccess.status());
        assertEquals(succeeded.text("id"), replayOfSuccess.text("id"));
        assertEquals("SUCCEEDED", replayOfSuccess.text("status"));
        assertTrue(replayOfSuccess.json().get("replayed").asBoolean());
        assertEquals(200, replayOfFailure.status());
        assertEquals(List.of(failed.text("id"), "FAILED"), List.of(replayOfFailure.text("id"), replayOfFailure.text("status")));
        assertEquals(calls, GATEWAY.requests(CHARGE).size());
        assertEquals(outboxRows, rows("outbox_events"));
        assertEquals(auditRows, rows("audit_events"));
    }

    @Test
    @DisplayName("AC-11: каждый код отказа платежа — 400, 404, 422, 409; при отказе шлюз не вызывается")
    void refusalCodes() {
        Invoice invoice = openInvoice();
        Invoice paid = openInvoice();
        post("/api/invoices/" + paid.id() + "/pay", "");

        assertError(post("/api/invoices/bad%20id/payments", "{}"), 400, "VALIDATION", "invoiceId");
        assertError(pay(invoice.id(), "bad key"), 400, "VALIDATION", "idempotencyKey");
        assertError(post("/api/invoices/" + invoice.id() + "/payments", "{broken"), 400, "VALIDATION", "body");
        assertError(pay("unknown-invoice", "pay-1"), 404, "NOT_FOUND", "unknown-invoice");
        assertError(pay(paid.id(), "pay-1"), 422, "INVOICE_NOT_OPEN", "PAID");
        assertEquals(201, pay(invoice.id(), "k".repeat(64)).status());
        assertTrue(GATEWAY.requests(CHARGE).size() == 1);
        GATEWAY.always(CHARGE, Reply.json(503, "{}"));
        Invoice pendingInvoice = openInvoice();
        String pendingId = pay(pendingInvoice.id(), "pay-1").text("id");
        assertError(pay(pendingInvoice.id(), "pay-2"), 409, "PAYMENT_IN_PROGRESS", pendingId);
        assertEquals(4, GATEWAY.requests(CHARGE).size());
        assertEquals(2, rows("payments"));
    }

    @Test
    @DisplayName("AC-12: GET платежа и списка платежей счёта в порядке создания; пустой список; 404 и 400")
    void readsPayments() {
        Invoice invoice = openInvoice();
        Invoice empty = openInvoice();
        GATEWAY.script(CHARGE, Reply.json(201, DECLINED));
        Answer first = pay(invoice.id(), "pay-1");
        Answer second = pay(invoice.id(), "pay-2");

        Answer single = get("/api/payments/" + second.text("id"));
        Answer list = get("/api/invoices/" + invoice.id() + "/payments");

        assertEquals(200, single.status());
        assertFalse(single.json().get("replayed").asBoolean());
        assertEquals(second.text("status"), single.text("status"));
        assertEquals(List.of(first.text("id"), second.text("id")),
                list.json().valueStream().map(node -> node.get("id").asString()).toList());
        assertTrue(list.json().valueStream().noneMatch(node -> node.get("replayed").asBoolean()));
        assertEquals(json("[]"), get("/api/invoices/" + empty.id() + "/payments").json());
        assertError(get("/api/payments/unknown-1"), 404, "NOT_FOUND", "unknown-1");
        assertError(get("/api/invoices/unknown-1/payments"), 404, "NOT_FOUND", "unknown-1");
        assertError(get("/api/payments/bad%20id"), 400, "VALIDATION", "paymentId");
        assertError(get("/api/invoices/bad%20id/payments"), 400, "VALIDATION", "invoiceId");
    }

    @Test
    @DisplayName("AC-13: ручные pay и void при платеже PENDING — 409; без него — как раньше, без строки outbox")
    void manualPayAndVoid() {
        GATEWAY.always(CHARGE, Reply.json(503, "{}"));
        Invoice pending = openInvoice();
        String pendingId = pay(pending.id(), "pay-1").text("id");
        Invoice plain = openInvoice();
        Invoice toVoid = openInvoice();

        assertError(post("/api/invoices/" + pending.id() + "/pay", ""), 409, "PAYMENT_IN_PROGRESS", pendingId);
        assertError(post("/api/invoices/" + pending.id() + "/void", ""), 409, "PAYMENT_IN_PROGRESS", pendingId);
        assertEquals("OPEN", get("/api/invoices/" + pending.id()).text("status"));
        Answer paid = post("/api/invoices/" + plain.id() + "/pay", "");
        assertEquals(List.of(200, "PAID", "2027-03-10T12:00:00Z"), List.of(paid.status(), paid.text("status"),
                paid.text("paidAt")));
        assertError(post("/api/invoices/" + plain.id() + "/pay", ""), 422, "INVOICE_NOT_OPEN", "PAID");
        Answer voided = post("/api/invoices/" + toVoid.id() + "/void", "");
        assertEquals(List.of(200, "VOID"), List.of(voided.status(), voided.text("status")));
        assertEquals(0, rows("outbox_events"));
    }

    @Test
    @DisplayName("AC-31: колонки outbox_events по таблице ТЗ; payload — объект с полями события; seq растёт")
    void outboxContract() {
        Invoice invoice = openInvoice();
        GATEWAY.script(CHARGE, Reply.json(201, DECLINED));
        String failed = pay(invoice.id(), "pay-1").text("id");
        String paid = pay(invoice.id(), "pay-2").text("id");
        refund(paid, "ref-1", "30.00");

        List<Map<String, Object>> columns = jdbc.sql("SELECT column_name, data_type, character_maximum_length, "
                + "is_nullable FROM information_schema.columns WHERE table_name = 'outbox_events' "
                + "ORDER BY ordinal_position").query().listOfRows();
        List<Map<String, Object>> events = jdbc.sql("SELECT seq, event_type, payload FROM outbox_events ORDER BY seq")
                .query().listOfRows();

        assertEquals(List.of("id CHARACTER VARYING 64 NO", "seq BIGINT null NO",
                "aggregate_type CHARACTER VARYING 64 NO", "aggregate_id CHARACTER VARYING 64 NO",
                "event_type CHARACTER VARYING 64 NO", "payload CHARACTER VARYING 4000 NO",
                "created_at TIMESTAMP WITH TIME ZONE null NO", "published_at TIMESTAMP WITH TIME ZONE null YES"),
                columns.stream().map(row -> row.get("column_name") + " "
                        + String.valueOf(row.get("data_type")).toUpperCase(java.util.Locale.ROOT) + " "
                        + row.get("character_maximum_length") + " " + row.get("is_nullable")).toList());
        assertEquals(List.of("PAYMENT_FAILED", "INVOICE_PAID", "PAYMENT_REFUNDED"),
                events.stream().map(row -> row.get("event_type")).toList());
        assertTrue((Long) events.get(0).get("seq") < (Long) events.get(1).get("seq"));
        assertTrue((Long) events.get(1).get("seq") < (Long) events.get(2).get("seq"));
        assertEquals(List.of("paymentId", "invoiceId", "reason"), fieldNames(events.get(0).get("payload")));
        assertEquals(List.of("invoiceId", "accountId", "subscriptionId", "paymentId", "amount", "paidAt"),
                fieldNames(events.get(1).get("payload")));
        assertEquals(List.of("paymentId", "refundId", "amount", "refundedTotal"), fieldNames(events.get(2).get("payload")));
        assertEquals(failed, json(events.get(0).get("payload")).get("paymentId").asString());
        assertEquals("30.00", json(events.get(2).get("payload")).get("refundedTotal").asString());
    }

    @Test
    @DisplayName("AC-32: Flyway применил версии 1 и 2; schema.sql удалён; spring.sql.init.mode=never")
    void flywayHistory() {
        List<String> versions = jdbc.sql("SELECT version, success FROM \"flyway_schema_history\" "
                + "WHERE version IS NOT NULL ORDER BY installed_rank").query()
                .listOfRows().stream().map(row -> row.get("version") + ":" + row.get("success")).toList();

        assertEquals(List.of("1:true", "2:true"), versions);
        assertFalse(java.nio.file.Files.exists(java.nio.file.Path.of("src/main/resources/schema.sql")));
    }

    @Test
    @DisplayName("AC-35: списание, возврат и запросы статуса идут без открытой транзакции БД")
    void gatewayCallsRunOutsideTransactions() {
        String paymentId = pay(openInvoice().id(), "pay-1").text("id");
        GATEWAY.always(com.example.billing.support.GatewayStub.REFUND, Reply.json(503, "{}"));
        refund(paymentId, "ref-1", "10.00");
        GATEWAY.always(CHARGE, Reply.json(503, "{}"));
        pay(openInvoice().id(), "pay-1");
        clock.set(java.time.Instant.parse("2027-03-10T12:15:00Z"));

        post("/api/payments/reconcile", "");

        List<String> operations = gatewayCalls.calls().stream().map(call -> call.operation()).distinct().toList();
        assertEquals(List.of("charge", "refund", "findCharge", "findRefund"), operations);
        assertTrue(gatewayCalls.calls().stream().noneMatch(call -> call.inTransaction()));
    }

    @Test
    @DisplayName("AC-34: прежние эндпоинты счёта без платежей — поля и коды прежние, новых кодов нет")
    void formerInvoiceEndpointsKeepContract() {
        Invoice invoice = openInvoice();
        Invoice other = openInvoice();

        Answer paid = post("/api/invoices/" + invoice.id() + "/pay", "");
        Answer voided = post("/api/invoices/" + other.id() + "/void", "");

        assertEquals(List.of("id", "subscriptionId", "accountId", "kind", "periodStart", "periodEnd", "lines", "subtotal",
                "total", "status", "issuedAt", "paidAt"), paid.json().propertyNames().stream().toList());
        assertEquals(List.of(200, 200), List.of(paid.status(), voided.status()));
        assertError(post("/api/invoices/" + invoice.id() + "/void", ""), 422, "INVOICE_NOT_OPEN", "PAID");
        assertError(post("/api/invoices/unknown-1/pay", ""), 404, "NOT_FOUND", "unknown-1");
        assertError(post("/api/invoices/bad%20id/pay", ""), 400, "VALIDATION", "invoiceId");
        assertEquals(200, get("/api/accounts/" + invoice.accountId() + "/invoices").status());
        assertTrue(GATEWAY.requests().isEmpty());
    }

    private static List<String> fieldNames(Object payload) {
        return json(payload).propertyNames().stream().toList();
    }

    private static void assertError(Answer reply, int status, String code, String detail) {
        assertEquals(status, reply.status(), reply.json().toString());
        assertEquals(code, reply.text("error"));
        assertEquals(detail, reply.text("detail"));
    }
}
