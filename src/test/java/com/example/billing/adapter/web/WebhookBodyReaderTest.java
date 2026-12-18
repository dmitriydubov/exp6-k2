package com.example.billing.adapter.web;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.example.billing.application.BillingException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.util.unit.DataSize;

@Tag("risk-input-cost")
class WebhookBodyReaderTest {

    private static final WebhookBodyReader READER = new WebhookBodyReader(DataSize.ofBytes(8));

    private static MockHttpServletRequest request(String body) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/payment-gateway/webhooks");
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        return request;
    }

    private static HttpServletRequest withoutDeclaredLength(HttpServletRequest request) {
        return new HttpServletRequestWrapper(request) {
            @Override
            public long getContentLengthLong() {
                return -1;
            }
        };
    }

    @Test
    @DisplayName("Предел тела вебхука: тело ровно в предел читается целиком, на байт больше — отказ PAYLOAD_TOO_LARGE")
    void bodyUpToLimitIsReadWhole() {
        assertArrayEquals("12345678".getBytes(StandardCharsets.UTF_8), READER.read(request("12345678")));
        assertThrows(PayloadTooLargeException.class, () -> READER.read(request("123456789")));
        assertEquals(0, READER.read(request("")).length);
    }

    @Test
    @DisplayName("Предел тела вебхука: тело без Content-Length читается до байта сверх предела, затем отказ")
    void streamedBodyIsCutAfterLimit() {
        assertArrayEquals("1234".getBytes(StandardCharsets.UTF_8), READER.read(withoutDeclaredLength(request("1234"))));
        assertThrows(PayloadTooLargeException.class,
                () -> READER.read(withoutDeclaredLength(request("1234567890"))));
    }

    @Test
    @DisplayName("Предел тела вебхука: заявленный Content-Length больше предела — отказ без чтения тела")
    void declaredLengthAboveLimitIsRefusedUnread() {
        HttpServletRequest declared = new HttpServletRequestWrapper(request("")) {
            @Override
            public long getContentLengthLong() {
                return 9;
            }

            @Override
            public ServletInputStream getInputStream() {
                throw new AssertionError("body must stay unread");
            }
        };

        assertThrows(PayloadTooLargeException.class, () -> READER.read(declared));
    }

    @Test
    @DisplayName("Предел тела вебхука: обрыв чтения тела — 400 VALIDATION body")
    void unreadableBodyIsValidationError() {
        HttpServletRequest broken = new HttpServletRequestWrapper(request("")) {
            @Override
            public ServletInputStream getInputStream() throws IOException {
                throw new IOException("connection reset");
            }
        };

        BillingException refusal = assertThrows(BillingException.class, () -> READER.read(broken));

        assertEquals("VALIDATION", refusal.code());
        assertEquals("body", refusal.detail());
    }
}
