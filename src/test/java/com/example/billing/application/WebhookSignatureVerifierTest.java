package com.example.billing.application;

import static com.example.billing.application.PaymentTestFixture.SECRET;
import static com.example.billing.application.PaymentTestFixture.T0;
import static com.example.billing.application.WebhookSigner.T0_SECONDS;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@Tag("risk-time")
@Tag("risk-input-cost")
class WebhookSignatureVerifierTest {

    private static final String VECTOR_BODY = "{\"eventId\":\"evt_1\",\"type\":\"charge.succeeded\",\"chargeId\":\"ch_1\","
            + "\"merchantReference\":\"pay-1\",\"occurredAt\":\"2027-03-10T11:59:00Z\",\"declineCode\":null}";
    private static final String VECTOR_V1 = "d453ef16060432e0a868a51533d1470ffe5ead7d75d6c9288fefd477a508e01e";
    private static final byte[] BODY = VECTOR_BODY.getBytes(StandardCharsets.UTF_8);

    private final WebhookSignatureVerifier verifier =
            new WebhookSignatureVerifier(SECRET, Duration.ofMinutes(5), Clock.fixed(T0, ZoneOffset.UTC));

    private BillingException refusal(String header, byte[] body) {
        BillingException refused = assertThrows(BillingException.class, () -> verifier.verify(header, body));
        assertEquals(BillingException.Kind.UNAUTHORIZED, refused.kind());
        return refused;
    }

    @Test
    @DisplayName("AC-15: вектор подписи из карточки принят, вектор с одной изменённой цифрой отвергнут")
    void acceptsCardVectorAndRejectsAlteredDigit() {
        assertEquals(146, BODY.length);
        assertEquals(VECTOR_V1, WebhookSigner.hex(SECRET, T0_SECONDS, BODY));

        assertDoesNotThrow(() -> verifier.verify("t=1804680000,v1=" + VECTOR_V1, BODY));
        BillingException altered = refusal("t=1804680000,v1=" + VECTOR_V1.replaceFirst("d453", "d454"), BODY);

        assertEquals(List.of("INVALID_SIGNATURE", "v1"), List.of(altered.code(), altered.detail()));
    }

    @Test
    @DisplayName("AC-14: заголовок не в формате t=<цифры>,v1=<подпись> — 401 INVALID_SIGNATURE, detail Gateway-Signature")
    void malformedHeaderIsInvalidSignature() {
        String hex = WebhookSigner.hex(SECRET, T0_SECONDS, BODY);
        List<String> headers = java.util.Arrays.asList(null, "garbage", "t=abc,v1=" + hex, "v1=" + hex + ",t=" + T0_SECONDS,
                "t=" + T0_SECONDS, "t=" + T0_SECONDS + ",v1=", "t=" + T0_SECONDS + ", v1=" + hex,
                "t=1234567890123456789,v1=" + hex, "t=" + T0_SECONDS + ",v1=" + "a".repeat(129),
                "t=" + T0_SECONDS + ",v1=ab,cd");
        for (String header : headers) {
            BillingException refused = refusal(header, BODY);
            assertEquals(List.of("INVALID_SIGNATURE", "Gateway-Signature"), List.of(refused.code(), refused.detail()));
        }
    }

    @Test
    @DisplayName("AC-14: t вне окна PT5M — 401 STALE_SIGNATURE, detail t; на границах окна подпись принимается")
    void timestampOutsideToleranceIsStale() {
        for (long t : new long[] {1_804_679_699L, 1_804_680_301L, 999_999_999_999_999_999L}) {
            BillingException refused = refusal(WebhookSigner.header(SECRET, t, BODY), BODY);
            assertEquals(List.of("STALE_SIGNATURE", "t"), List.of(refused.code(), refused.detail()));
        }
        assertDoesNotThrow(() -> verifier.verify(WebhookSigner.header(SECRET, 1_804_679_700L, BODY), BODY));
        assertDoesNotThrow(() -> verifier.verify(WebhookSigner.header(SECRET, 1_804_680_300L, BODY), BODY));
    }

    @Test
    @DisplayName("AC-14: устаревший t с неверной подписью — STALE_SIGNATURE: давность проверяется раньше подписи")
    void staleCheckPrecedesSignatureCheck() {
        BillingException refused = refusal("t=1804679000,v1=" + "0".repeat(64), BODY);

        assertEquals("STALE_SIGNATURE", refused.code());
    }

    @Test
    @DisplayName("AC-14: чужой секрет, изменённый байт тела, v1 в верхнем регистре — 401 INVALID_SIGNATURE, detail v1")
    void wrongSignatureIsRejectedWithV1() {
        byte[] altered = BODY.clone();
        altered[altered.length - 2] = 'X';
        String upper = "t=" + T0_SECONDS + ",v1=" + WebhookSigner.hex(SECRET, T0_SECONDS, BODY).toUpperCase(Locale.ROOT);
        List<BillingException> refusals = List.of(
                refusal(WebhookSigner.header("another-secret", T0_SECONDS, BODY), BODY),
                refusal(WebhookSigner.header(SECRET, T0_SECONDS, BODY), altered),
                refusal(upper, BODY));

        for (BillingException refused : refusals) {
            assertEquals(List.of("INVALID_SIGNATURE", "v1"), List.of(refused.code(), refused.detail()));
        }
    }

    @Test
    @DisplayName("AC-14: заголовок из 4000 символов отвергается быстрее 1 с")
    void longHeaderIsRejectedQuickly() {
        String header = "t=" + "1".repeat(3998);

        BillingException refused = assertTimeoutPreemptively(Duration.ofSeconds(1), () -> refusal(header, BODY));

        assertEquals("Gateway-Signature", refused.detail());
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("AC-41: секрет и заголовок подписи не попадают в лог и тексты исключений")
    void secretAndSignatureDoNotLeak(CapturedOutput output) {
        String valid = WebhookSigner.header(SECRET, T0_SECONDS, BODY);
        String foreign = WebhookSigner.header("another-secret", T0_SECONDS, BODY);
        verifier.verify(valid, BODY);

        List<BillingException> refusals = List.of(refusal(foreign, BODY), refusal("t=1,v1=" + VECTOR_V1, BODY),
                refusal("garbage-" + SECRET, BODY));

        for (BillingException refused : refusals) {
            assertFalse(refused.getMessage().contains(SECRET));
            assertFalse(refused.getMessage().contains(VECTOR_V1));
            assertFalse(refused.getMessage().contains(foreign.substring(foreign.indexOf("v1=") + 3)));
            assertFalse(refused.detail().contains("="));
        }
        assertFalse(output.getAll().contains(SECRET));
        assertFalse(output.getAll().contains(valid));
    }
}
