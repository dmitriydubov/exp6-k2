package com.example.billing.application;

import static com.example.billing.application.PaymentTestFixture.T0;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.domain.PaymentStatus;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("risk-time")
@Tag("risk-infra-errors")
class GatewayRetrierTest {

    private static Supplier<GatewayReply<String>> answers(List<GatewayReply<String>> replies, List<Integer> calls) {
        Deque<GatewayReply<String>> queue = new ArrayDeque<>(replies);
        return () -> {
            calls.add(calls.size() + 1);
            return queue.isEmpty() ? GatewayReplies.unavailable() : queue.poll();
        };
    }

    @Test
    @DisplayName("AC-8: умолчания — паузы PT0.2S и PT0.4S перед вторым и третьим вызовом, часы не двигаются")
    void defaultBackoffDoublesBetweenThreeCalls() {
        PaymentTestFixture fx = new PaymentTestFixture();
        fx.gateway.alwaysCharge(GatewayReplies.unavailable());

        fx.pay(fx.openInvoice("org-a"), "pay-1");

        assertEquals(List.of(Duration.ofMillis(200), Duration.ofMillis(400)), fx.pause.pauses());
        assertEquals(T0, fx.billing.clock.instant());
    }

    @Test
    @DisplayName("AC-8: max-attempts 5, initial-backoff PT0.1S — паузы 0.1, 0.2, 0.4, 0.8 с")
    void configuredBackoffDoublesUpToMaxAttempts() {
        RecordingPause pause = new RecordingPause();
        GatewayRetrier retrier = new GatewayRetrier(new RetryPolicy(5, Duration.ofMillis(100)), pause);
        List<Integer> calls = new java.util.ArrayList<>();

        Attempted<String> attempted = retrier.call(answers(List.of(), calls));

        assertEquals(5, attempted.attempts());
        assertEquals(5, calls.size());
        assertEquals(GatewayReplyKind.UNAVAILABLE, attempted.reply().kind());
        assertEquals(List.of(Duration.ofMillis(100), Duration.ofMillis(200), Duration.ofMillis(400),
                Duration.ofMillis(800)), pause.pauses());
    }

    @Test
    @DisplayName("AC-8: после итога пауз и вызовов больше нет")
    void resultStopsRepeats() {
        RecordingPause pause = new RecordingPause();
        GatewayRetrier retrier = new GatewayRetrier(new RetryPolicy(5, Duration.ofMillis(100)), pause);
        List<Integer> calls = new java.util.ArrayList<>();

        Attempted<String> attempted = retrier.call(answers(
                List.of(GatewayReplies.unavailable(), GatewayReplies.accepted("receipt")), calls));

        assertEquals(2, attempted.attempts());
        assertEquals(2, calls.size());
        assertEquals("receipt", attempted.reply().receipt().orElseThrow());
        assertEquals(List.of(Duration.ofMillis(100)), pause.pauses());
    }

    @Test
    @DisplayName("AC-8: после отказа 400/409/422 пауз и вызовов больше нет")
    void refusalStopsRepeats() {
        RecordingPause pause = new RecordingPause();
        GatewayRetrier retrier = new GatewayRetrier(new RetryPolicy(5, Duration.ofMillis(100)), pause);
        List<Integer> calls = new java.util.ArrayList<>();

        Attempted<String> attempted = retrier.call(answers(List.of(GatewayReplies.rejected(409)), calls));

        assertEquals(1, attempted.attempts());
        assertEquals(409, attempted.reply().httpStatus());
        assertTrue(pause.pauses().isEmpty());
    }

    @Test
    @DisplayName("AC-8: прерванная пауза восстанавливает флаг прерывания и прекращает повторы, платёж PENDING")
    void interruptedPauseStopsRepeatsWithUnknownOutcome() {
        PaymentTestFixture fx = new PaymentTestFixture();
        fx.gateway.alwaysCharge(GatewayReplies.unavailable());
        fx.pause.interruptOnPause(1);

        try {
            var payment = fx.pay(fx.openInvoice("org-a"), "pay-1").record();

            assertTrue(Thread.currentThread().isInterrupted());
            assertEquals(1, fx.gateway.calls().size());
            assertEquals(1, payment.attempts());
            assertEquals(PaymentStatus.PENDING, payment.status());
        } finally {
            assertTrue(Thread.interrupted());
        }
        assertFalse(Thread.currentThread().isInterrupted());
    }
}
