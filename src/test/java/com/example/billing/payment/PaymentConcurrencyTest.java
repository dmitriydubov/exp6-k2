package com.example.billing.payment;

import static com.example.billing.application.WebhookSigner.T0_SECONDS;
import static com.example.billing.support.GatewayStub.CHARGE;
import static com.example.billing.support.GatewayStub.CHARGE_LOOKUP;
import static com.example.billing.support.GatewayStub.REFUND;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.application.WebhookSigner;
import com.example.billing.support.GatewayStub;
import com.example.billing.support.GatewayStub.Reply;
import com.example.billing.support.StandardPaymentApiSupport;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntFunction;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("risk-race")
@Tag("risk-replay")
@Tag("risk-atomicity")
@Tag("risk-infra-errors")
@Tag("risk-money")
class PaymentConcurrencyTest extends StandardPaymentApiSupport {

    private static final int THREADS = 10;

    @Autowired
    private PlatformTransactionManager transactions;

    private static List<Answer> inParallel(int count, IntFunction<Answer> request) {
        ExecutorService pool = Executors.newFixedThreadPool(count);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<CompletableFuture<Answer>> answers = new ArrayList<>();
            for (int index = 0; index < count; index++) {
                int number = index;
                answers.add(CompletableFuture.supplyAsync(() -> {
                    awaitStart(start);
                    return request.apply(number);
                }, pool));
            }
            start.countDown();
            return answers.stream().map(CompletableFuture::join).toList();
        } finally {
            pool.shutdownNow();
        }
    }

    private static void awaitStart(CountDownLatch start) {
        try {
            start.await();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private static long count(Collection<Answer> answers, int status) {
        return answers.stream().filter(answer -> answer.status() == status).count();
    }

    private static void assertNoServerErrors(Collection<Answer> answers) {
        assertTrue(answers.stream().allMatch(answer -> answer.status() < 500), answers.toString());
    }

    private String pendingPayment(String invoiceId) {
        GATEWAY.script(CHARGE, Reply.json(201, "{\"chargeId\":\"ch_2\",\"status\":\"PENDING\",\"declineCode\":null}"));
        return pay(invoiceId, "pay-1").text("id");
    }

    private Answer deliver(String eventId, String paymentId) {
        String body = "{\"eventId\":\"" + eventId + "\",\"type\":\"charge.succeeded\",\"chargeId\":\"ch_9\","
                + "\"merchantReference\":\"" + paymentId + "\",\"occurredAt\":\"2027-03-10T11:59:00Z\"}";
        return webhook(body, WebhookSigner.header(T0_SECONDS, body));
    }

    private int invoicePaidRows(String invoiceId) {
        return (int) outbox(invoiceId).stream().filter(row -> "INVOICE_PAID".equals(row.get("event_type"))).count();
    }

    @Test
    @DisplayName("AC-9: пока шлюз держит вызов — платёж PENDING с attempts 0, pay и pay-2 — 409, повтор pay-1 — 200; затем 201")
    void requestsWhileGatewayCallHangs() throws Exception {
        Invoice invoice = openInvoice();
        GATEWAY.holdNextCharge();
        CompletableFuture<Answer> first = CompletableFuture.supplyAsync(() -> pay(invoice.id(), "pay-1"));
        await().atMost(Duration.ofSeconds(5)).until(() -> GATEWAY.requests(CHARGE).size() == 1);

        Answer list = get("/api/invoices/" + invoice.id() + "/payments");
        String paymentId = list.json().get(0).get("id").asString();
        Answer manual = post("/api/invoices/" + invoice.id() + "/pay", "");
        Answer second = pay(invoice.id(), "pay-2");
        Answer replay = pay(invoice.id(), "pay-1");

        assertFalse(first.isDone());
        assertEquals(1, list.json().size());
        assertEquals(List.of("PENDING", "0", "null"), List.of(list.json().get(0).get("status").asString(),
                list.json().get(0).get("attempts").asString(), list.json().get(0).get("chargeId").toString()));
        assertEquals(List.of(409, "PAYMENT_IN_PROGRESS", paymentId), List.of(manual.status(), manual.text("error"),
                manual.text("detail")));
        assertEquals(List.of(409, "PAYMENT_IN_PROGRESS"), List.of(second.status(), second.text("error")));
        assertEquals(List.of(200, "PENDING", paymentId), List.of(replay.status(), replay.text("status"), replay.text("id")));
        assertTrue(replay.json().get("replayed").asBoolean());
        assertEquals(1, GATEWAY.requests(CHARGE).size());
        GATEWAY.releaseHeldCharge();
        Answer completed = first.get(10, TimeUnit.SECONDS);
        assertEquals(List.of(201, "SUCCEEDED"), List.of(completed.status(), completed.text("status")));
    }

    @Test
    @DisplayName("AC-19: 10 одинаковых доставок — один APPLIED и 9 DUPLICATE; 10 разных — один APPLIED и 9 ALREADY_FINAL")
    void parallelWebhookDeliveries() {
        Invoice same = openInvoice();
        String samePayment = pendingPayment(same.id());
        Invoice different = openInvoice();
        String differentPayment = pendingPayment(different.id());

        List<Answer> duplicates = inParallel(THREADS, index -> deliver("evt_1", samePayment));
        List<Answer> distinct = inParallel(THREADS, index -> deliver("evt_d" + index, differentPayment));

        assertNoServerErrors(duplicates);
        assertNoServerErrors(distinct);
        assertEquals(List.of(1L, 9L), List.of(duplicates.stream().filter(a -> "APPLIED".equals(a.text("outcome"))).count(),
                duplicates.stream().filter(a -> "DUPLICATE".equals(a.text("outcome"))).count()));
        assertEquals(List.of(1L, 9L), List.of(distinct.stream().filter(a -> "APPLIED".equals(a.text("outcome"))).count(),
                distinct.stream().filter(a -> "ALREADY_FINAL".equals(a.text("outcome"))).count()));
        for (Invoice invoice : List.of(same, different)) {
            assertEquals(1, invoicePaidRows(invoice.id()));
        }
        assertEquals(List.of("PAYMENT_SUCCEEDED"), auditTypes("PAYMENT", samePayment));
        assertEquals(List.of("PAYMENT_SUCCEEDED"), auditTypes("PAYMENT", differentPayment));
    }

    @Test
    @DisplayName("AC-19: доставка и сверка одновременно — статус меняется один раз, одна строка INVOICE_PAID и одно событие аудита")
    void webhookRacesReconciliation() {
        GATEWAY.always(CHARGE_LOOKUP, Reply.json(200, "{\"chargeId\":\"ch_7\",\"status\":\"SUCCEEDED\",\"declineCode\":null}"));
        for (int run = 0; run < 5; run++) {
            clock.set(T0);
            Invoice invoice = openInvoice();
            String paymentId = pendingPayment(invoice.id());
            clock.set(Instant.parse("2027-03-10T12:15:00Z"));
            String body = "{\"eventId\":\"evt_race_" + run + "\",\"type\":\"charge.succeeded\",\"chargeId\":\"ch_9\","
                    + "\"merchantReference\":\"" + paymentId + "\",\"occurredAt\":\"2027-03-10T12:14:00Z\"}";
            String signature = WebhookSigner.header(1_804_680_900L, body);

            List<Answer> answers = inParallel(2, index -> index == 0 ? webhook(body, signature)
                    : post("/api/payments/reconcile", ""));

            assertNoServerErrors(answers);
            assertEquals(1, invoicePaidRows(invoice.id()));
            assertEquals(List.of("PAYMENT_SUCCEEDED"), auditTypes("PAYMENT", paymentId));
            assertEquals("SUCCEEDED", get("/api/payments/" + paymentId).text("status"));
        }
    }

    @Test
    @DisplayName("AC-28: 10 параллельных возвратов по 20.00 — шесть 201 и четыре 422, остаток не уходит в минус; одинаковые ref-x — один возврат")
    void parallelRefundsStayWithinPayment() {
        GATEWAY.always(REFUND, GatewayStub.REFUNDED.delayedBy(Duration.ofMillis(100)));
        String paymentId = pay(openInvoice().id(), "pay-1").text("id");
        AtomicBoolean sampling = new AtomicBoolean(true);
        AtomicReference<BigDecimal> maxCommitted = new AtomicReference<>(BigDecimal.ZERO);
        CompletableFuture<Void> sampler = CompletableFuture.runAsync(() -> {
            while (sampling.get()) {
                BigDecimal committed = jdbc.sql("SELECT COALESCE(SUM(amount), 0) FROM refunds WHERE payment_id = :id "
                        + "AND status IN ('SUCCEEDED', 'PENDING')").param("id", paymentId).query(BigDecimal.class).single();
                maxCommitted.accumulateAndGet(committed, BigDecimal::max);
            }
        });

        List<Answer> answers = inParallel(THREADS, index -> refund(paymentId, "ref-" + index, "20.00"));
        sampling.set(false);
        sampler.join();

        assertNoServerErrors(answers);
        assertEquals(6, count(answers, 201));
        assertEquals(4, answers.stream().filter(a -> "REFUND_EXCEEDS_PAYMENT".equals(a.text("error"))).count());
        Answer payment = get("/api/payments/" + paymentId);
        assertEquals(List.of("120.00", "PARTIALLY_REFUNDED"), List.of(payment.text("refundedAmount"), payment.text("status")));
        BigDecimal succeeded = jdbc.sql("SELECT SUM(amount) FROM refunds WHERE payment_id = :id AND status = 'SUCCEEDED'")
                .param("id", paymentId).query(BigDecimal.class).single();
        assertEquals(0, new BigDecimal("120.00").compareTo(succeeded));
        assertTrue(maxCommitted.get().compareTo(new BigDecimal("120.50")) <= 0, maxCommitted.get().toString());

        String other = pay(openInvoice().id(), "pay-1").text("id");
        int calls = GATEWAY.requests(REFUND).size();
        List<Answer> same = inParallel(THREADS, index -> refund(other, "ref-x", "20.00"));
        assertNoServerErrors(same);
        assertEquals(1, count(same, 201));
        assertEquals(9, same.stream().filter(a -> a.status() == 200 && a.json().get("replayed").asBoolean()).count());
        assertEquals(calls + 1, GATEWAY.requests(REFUND).size());
        assertEquals(1, get("/api/payments/" + other + "/refunds").json().size());
    }

    @Test
    @DisplayName("AC-29: 10 платежей с разными ключами — один платёж и один вызов; 10 одинаковых — один платёж, остальные replayed")
    void parallelPaymentsOfOneInvoice() {
        GATEWAY.always(CHARGE, GatewayStub.CHARGED.delayedBy(Duration.ofMillis(200)));
        Invoice invoice = openInvoice();

        List<Answer> distinct = inParallel(THREADS, index -> pay(invoice.id(), "pay-" + index));

        assertNoServerErrors(distinct);
        assertEquals(1, count(distinct, 201));
        assertTrue(distinct.stream().filter(a -> a.status() != 201).allMatch(a ->
                "PAYMENT_IN_PROGRESS".equals(a.text("error")) || "INVOICE_NOT_OPEN".equals(a.text("error"))));
        assertEquals(1, get("/api/invoices/" + invoice.id() + "/payments").json().size());
        assertEquals(1, GATEWAY.requests(CHARGE).size());

        Invoice replayed = openInvoice();
        List<Answer> same = inParallel(THREADS, index -> pay(replayed.id(), "pay-1"));

        assertNoServerErrors(same);
        assertEquals(1, count(same, 201));
        assertEquals(9, same.stream().filter(a -> a.status() == 200 && a.json().get("replayed").asBoolean()).count());
        assertEquals(1, get("/api/invoices/" + replayed.id() + "/payments").json().size());
        assertEquals(2, GATEWAY.requests(CHARGE).size());
        assertEquals(1, invoicePaidRows(invoice.id()));
    }

    @Test
    @DisplayName("AC-29: платёж одновременно с ручными pay и void — выигрывает ровно одна операция, 20 повторов")
    void paymentRacesManualPayAndVoid() {
        GATEWAY.always(CHARGE, GatewayStub.CHARGED.delayedBy(Duration.ofMillis(20)));
        for (String manual : List.of("pay", "void")) {
            for (int run = 0; run < 20; run++) {
                Invoice invoice = openInvoice();
                int callsBefore = GATEWAY.requests(CHARGE).size();

                List<Answer> answers = inParallel(2, index -> index == 0 ? pay(invoice.id(), "pay-1")
                        : post("/api/invoices/" + invoice.id() + "/" + manual, ""));

                assertNoServerErrors(answers);
                Answer payment = answers.get(0);
                Answer manualAnswer = answers.get(1);
                if (payment.status() == 201) {
                    assertTrue(List.of(409, 422).contains(manualAnswer.status()), manualAnswer.json().toString());
                    assertEquals(callsBefore + 1, GATEWAY.requests(CHARGE).size());
                } else {
                    assertEquals(200, manualAnswer.status());
                    assertEquals(List.of(422, "INVOICE_NOT_OPEN"), List.of(payment.status(), payment.text("error")));
                    assertEquals(callsBefore, GATEWAY.requests(CHARGE).size());
                }
                assertTrue(invoicePaidRows(invoice.id()) <= 1);
            }
        }
    }

    @Test
    @DisplayName("AC-42: строка счёта заблокирована дольше таймаута — 409 CONCURRENT_MODIFICATION через ~2 с, платёж не создан")
    void lockTimeoutAnswersConflict() throws Exception {
        Invoice invoice = openInvoice();
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(1);
        CompletableFuture<Void> holder = CompletableFuture.runAsync(() -> new TransactionTemplate(transactions)
                .executeWithoutResult(status -> {
                    jdbc.sql("SELECT id FROM invoices WHERE id = :id FOR UPDATE").param("id", invoice.id())
                            .query(String.class).single();
                    locked.countDown();
                    awaitStart(done);
                }));
        assertTrue(locked.await(5, TimeUnit.SECONDS));

        long started = System.nanoTime();
        Answer answer = pay(invoice.id(), "pay-1");
        Duration waited = Duration.ofNanos(System.nanoTime() - started);
        done.countDown();
        holder.get(5, TimeUnit.SECONDS);

        assertEquals(409, answer.status());
        assertEquals(json("{\"error\":\"CONCURRENT_MODIFICATION\",\"detail\":\"transaction\"}"), answer.json());
        assertTrue(waited.compareTo(Duration.ofMillis(1500)) > 0 && waited.compareTo(Duration.ofSeconds(4)) < 0,
                waited.toString());
        assertEquals(0, rows("payments"));
        assertTrue(GATEWAY.requests(CHARGE).isEmpty());
    }
}
