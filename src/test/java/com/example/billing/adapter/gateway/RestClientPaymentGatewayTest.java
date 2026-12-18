package com.example.billing.adapter.gateway;

import static com.example.billing.support.GatewayStub.CHARGE;
import static com.example.billing.support.GatewayStub.CHARGE_LOOKUP;
import static com.example.billing.support.GatewayStub.REFUND;
import static com.example.billing.support.GatewayStub.REFUND_LOOKUP;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.application.ChargeReceipt;
import com.example.billing.application.GatewayChargeStatus;
import com.example.billing.application.GatewayRefundStatus;
import com.example.billing.application.GatewayReply;
import com.example.billing.application.GatewayReplyKind;
import com.example.billing.application.RefundReceipt;
import com.example.billing.domain.Money;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundStatus;
import com.example.billing.support.GatewayStub;
import com.example.billing.support.GatewayStub.Reply;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@Tag("risk-infra-errors")
@Tag("risk-storage")
class RestClientPaymentGatewayTest {

    private static final GatewayStub STUB = GatewayStub.start();
    private static final Instant T0 = Instant.parse("2027-03-10T12:00:00Z");
    private static final Payment PAYMENT = new Payment("pay-id-1", "inv-1", "acc-1", "pay-1", Money.parse("120.50"),
            Money.ZERO, PaymentStatus.PENDING, null, null, 0, T0, T0);
    private static final Refund REFUND_30 = new Refund("ref-id-1", "pay-id-1", "ref-1", Money.parse("30"),
            RefundStatus.PENDING, null, null, T0, T0);

    private RestClientPaymentGateway gateway;

    private static RestClientPaymentGateway gateway(String baseUrl, String currency, Duration readTimeout) {
        return new RestClientPaymentGateway(
                GatewayHttpClients.restClient(baseUrl, Duration.ofSeconds(1), readTimeout), currency);
    }

    private GatewayReply<ChargeReceipt> chargeAnswering(Reply reply) {
        STUB.script(CHARGE, reply);
        return gateway.charge(PAYMENT);
    }

    @BeforeEach
    void resetStub() {
        STUB.reset();
        gateway = gateway(STUB.baseUrl(), "USD", Duration.ofMillis(300));
    }

    @AfterAll
    static void releaseStub() {
        STUB.releaseHeldCharge();
    }

    @Test
    @DisplayName("AC-38: 201 SUCCEEDED, PENDING, DECLINED — итог с chargeId и кодом отказа; запрос списания по контракту")
    void createdChargeIsResult() {
        GatewayReply<ChargeReceipt> succeeded = chargeAnswering(GatewayStub.CHARGED);
        GatewayReply<ChargeReceipt> pending = chargeAnswering(
                Reply.json(201, "{\"chargeId\":\"ch_2\",\"status\":\"PENDING\",\"declineCode\":null,\"extra\":1}"));
        GatewayReply<ChargeReceipt> declined = chargeAnswering(
                Reply.json(201, "{\"chargeId\":\"ch_3\",\"status\":\"DECLINED\",\"declineCode\":\"insufficient_funds\"}"));

        assertEquals(Optional.of(new ChargeReceipt("ch_1", GatewayChargeStatus.SUCCEEDED, "")), succeeded.receipt());
        assertEquals(GatewayReplyKind.ACCEPTED, succeeded.kind());
        assertEquals(new ChargeReceipt("ch_2", GatewayChargeStatus.PENDING, ""), pending.receipt().orElseThrow());
        assertEquals(new ChargeReceipt("ch_3", GatewayChargeStatus.DECLINED, "insufficient_funds"),
                declined.receipt().orElseThrow());
        GatewayStub.Request request = STUB.requests(CHARGE).get(0);
        assertEquals("application/json", request.contentType());
        assertEquals("pay-id-1", request.idempotencyKey());
        assertEquals("{\"merchantReference\":\"pay-id-1\",\"amount\":\"120.50\",\"currency\":\"USD\","
                + "\"description\":\"Invoice inv-1\"}", request.body());
    }

    @Test
    @DisplayName("AC-2: валюта списания — из billing.gateway.currency")
    void currencyComesFromSettings() {
        gateway(STUB.baseUrl(), "EUR", Duration.ofSeconds(1)).charge(PAYMENT);

        assertTrue(STUB.requests(CHARGE).get(0).body().contains("\"currency\":\"EUR\""));
    }

    @ParameterizedTest(name = "AC-38: ответ {0} на списание — отказ без повторов")
    @ValueSource(ints = {400, 409, 422})
    void refusalsAreRejected(int status) {
        GatewayReply<ChargeReceipt> reply = chargeAnswering(Reply.json(status, "{\"error\":\"bad\"}"));

        assertEquals(GatewayReplyKind.REJECTED, reply.kind());
        assertEquals(status, reply.httpStatus());
        assertTrue(reply.receipt().isEmpty());
    }

    @ParameterizedTest(name = "AC-38: ответ {0} на списание — временная ошибка")
    @ValueSource(ints = {200, 202, 301, 401, 403, 404, 429, 500, 502, 503, 504})
    void otherStatusesAreTemporary(int status) {
        GatewayReply<ChargeReceipt> reply = chargeAnswering(Reply.json(status, "{\"chargeId\":\"ch_1\",\"status\":\"SUCCEEDED\"}"));

        assertEquals(GatewayReplyKind.UNAVAILABLE, reply.kind());
    }

    @ParameterizedTest(name = "AC-38: 201 с телом {0} — временная ошибка")
    @ValueSource(strings = {"not json", "[]", "null", "{\"chargeId\":\"ch_1\",\"status\":\"REFUNDED\"}",
        "{\"chargeId\":\"\",\"status\":\"SUCCEEDED\"}", "{\"chargeId\":\"   \",\"status\":\"SUCCEEDED\"}",
        "{\"status\":\"SUCCEEDED\"}", "{\"chargeId\":\"ch_1\"}"})
    void unreadableCreatedBodyIsTemporary(String body) {
        assertEquals(GatewayReplyKind.UNAVAILABLE, chargeAnswering(Reply.json(201, body)).kind());
    }

    @Test
    @DisplayName("AC-38: chargeId или declineCode длиннее 200 символов — временная ошибка, 200 символов — итог")
    void identifiersLongerThanColumnAreTemporary() {
        String longId = "c".repeat(201);
        String fitting = "c".repeat(200);

        assertEquals(GatewayReplyKind.UNAVAILABLE, chargeAnswering(Reply.json(201,
                "{\"chargeId\":\"" + longId + "\",\"status\":\"SUCCEEDED\"}")).kind());
        assertEquals(GatewayReplyKind.UNAVAILABLE, chargeAnswering(Reply.json(201,
                "{\"chargeId\":\"ch_1\",\"status\":\"DECLINED\",\"declineCode\":\"" + longId + "\"}")).kind());
        assertEquals(new ChargeReceipt(fitting, GatewayChargeStatus.DECLINED, fitting), chargeAnswering(Reply.json(201,
                "{\"chargeId\":\"" + fitting + "\",\"status\":\"DECLINED\",\"declineCode\":\"" + fitting + "\"}"))
                .receipt().orElseThrow());
    }

    @Test
    @DisplayName("AC-38: таймаут ответа и отказ соединения — временная ошибка")
    void timeoutAndRefusedConnectionAreTemporary() {
        long started = System.nanoTime();
        GatewayReply<ChargeReceipt> timedOut = chargeAnswering(GatewayStub.CHARGED.delayedBy(Duration.ofSeconds(1)));
        Duration waited = Duration.ofNanos(System.nanoTime() - started);
        GatewayReply<ChargeReceipt> refused = gateway(GatewayStub.closedPortUrl(), "USD", Duration.ofSeconds(1))
                .charge(PAYMENT);

        assertEquals(GatewayReplyKind.UNAVAILABLE, timedOut.kind());
        assertTrue(waited.compareTo(Duration.ofMillis(900)) < 0, waited.toString());
        assertEquals(GatewayReplyKind.UNAVAILABLE, refused.kind());
    }

    @Test
    @DisplayName("AC-38: возврат — 201 SUCCEEDED и FAILED итог, отказ 422, запрос возврата по контракту")
    void refundAnswers() {
        STUB.script(REFUND, GatewayStub.REFUNDED, Reply.json(201, "{\"refundId\":\"re_2\",\"status\":\"FAILED\"}"),
                Reply.json(422, "{}"), Reply.json(201, "{\"refundId\":\"re_3\",\"status\":\"PENDING\"}"),
                Reply.json(201, "{\"refundId\":\"" + "r".repeat(201) + "\",\"status\":\"SUCCEEDED\"}"));

        List<GatewayReply<RefundReceipt>> replies = List.of(gateway.refund(REFUND_30, "ch_1"),
                gateway.refund(REFUND_30, "ch_1"), gateway.refund(REFUND_30, "ch_1"), gateway.refund(REFUND_30, "ch_1"),
                gateway.refund(REFUND_30, "ch_1"));

        assertEquals(new RefundReceipt("re_1", GatewayRefundStatus.SUCCEEDED), replies.get(0).receipt().orElseThrow());
        assertEquals(new RefundReceipt("re_2", GatewayRefundStatus.FAILED), replies.get(1).receipt().orElseThrow());
        assertEquals(List.of(GatewayReplyKind.REJECTED, GatewayReplyKind.UNAVAILABLE, GatewayReplyKind.UNAVAILABLE),
                replies.subList(2, 5).stream().map(GatewayReply::kind).toList());
        assertEquals(422, replies.get(2).httpStatus());
        GatewayStub.Request request = STUB.requests(REFUND).get(0);
        assertEquals("ref-id-1", request.idempotencyKey());
        assertEquals("application/json", request.contentType());
        assertEquals("{\"chargeId\":\"ch_1\",\"merchantReference\":\"ref-id-1\",\"amount\":\"30.00\"}", request.body());
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("AC-38: временная ошибка и отказ шлюза пишутся в журнал с операцией, записью и кодом; итог и 404 статуса — нет")
    void temporaryFailuresAndRefusalsAreLogged(CapturedOutput output) {
        chargeAnswering(Reply.json(503, "{\"secretish\":\"body\"}"));
        chargeAnswering(Reply.json(422, "{}"));
        chargeAnswering(GatewayStub.CHARGED);
        STUB.script(CHARGE_LOOKUP, Reply.json(404, "{}"));
        gateway.findCharge("pay-id-2");
        gateway(GatewayStub.closedPortUrl(), "USD", Duration.ofSeconds(1)).findRefund("ref-id-9");

        String log = output.getOut();
        assertTrue(log.contains("Gateway POST /v1/charges for pay-id-1 answered HTTP 503: UNAVAILABLE"), log);
        assertTrue(log.contains("Gateway POST /v1/charges for pay-id-1 answered HTTP 422: REJECTED"), log);
        assertTrue(log.contains("Gateway GET /v1/refunds for ref-id-9 failed: ResourceAccessException"), log);
        assertEquals(2, log.split("answered HTTP", -1).length - 1, log);
        assertFalse(log.contains("pay-id-2"), log);
        assertFalse(log.contains("secretish"), log);
    }

    @Test
    @DisplayName("AC-38: запрос статуса — 200 итог, 404 не создавалось, прочее — временная ошибка, без повторов")
    void statusQueries() {
        STUB.script(CHARGE_LOOKUP, Reply.json(200, "{\"chargeId\":\"ch_7\",\"status\":\"SUCCEEDED\",\"declineCode\":null}"),
                Reply.json(404, "{}"), Reply.json(500, "{}"), Reply.json(200, "garbage"), Reply.json(400, "{}"));
        STUB.script(REFUND_LOOKUP, Reply.json(200, "{\"refundId\":\"re_7\",\"status\":\"SUCCEEDED\"}"),
                Reply.json(404, "{}"), Reply.json(201, "{\"refundId\":\"re_7\",\"status\":\"SUCCEEDED\"}"));

        List<GatewayReplyKind> charges = List.of(gateway.findCharge("pay-id-1").kind(), gateway.findCharge("pay-id-1").kind(),
                gateway.findCharge("pay-id-1").kind(), gateway.findCharge("pay-id-1").kind(),
                gateway.findCharge("pay-id-1").kind());
        GatewayReply<RefundReceipt> refund = gateway.findRefund("ref-id-1");

        assertEquals(List.of(GatewayReplyKind.ACCEPTED, GatewayReplyKind.NOT_FOUND, GatewayReplyKind.UNAVAILABLE,
                GatewayReplyKind.UNAVAILABLE, GatewayReplyKind.UNAVAILABLE), charges);
        assertEquals(new RefundReceipt("re_7", GatewayRefundStatus.SUCCEEDED), refund.receipt().orElseThrow());
        assertEquals(GatewayReplyKind.NOT_FOUND, gateway.findRefund("ref-id-1").kind());
        assertEquals(GatewayReplyKind.UNAVAILABLE, gateway.findRefund("ref-id-1").kind());
        assertEquals("merchantReference=pay-id-1", STUB.requests(CHARGE_LOOKUP).get(0).query());
        assertEquals("merchantReference=ref-id-1", STUB.requests(REFUND_LOOKUP).get(0).query());
        assertEquals(5, STUB.requests(CHARGE_LOOKUP).size());
    }
}
