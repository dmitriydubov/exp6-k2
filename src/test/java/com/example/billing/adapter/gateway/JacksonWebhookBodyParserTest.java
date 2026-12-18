package com.example.billing.adapter.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.application.WebhookBody;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class JacksonWebhookBodyParserTest {

    private final JacksonWebhookBodyParser parser = new JacksonWebhookBodyParser();

    private Optional<WebhookBody> parse(String body) {
        return parser.parse(body.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("AC-16: JSON-объект читается при любом порядке ключей и пробелах, неизвестные поля не мешают")
    void readsObjectFields() {
        WebhookBody body = parse("{ \"type\" : \"charge.succeeded\",\n \"eventId\":\"evt_1\", \"chargeId\":\"ch_1\","
                + "\"merchantReference\":\"pay-1\",\"occurredAt\":\"2027-03-10T11:59:00Z\",\"declineCode\":null,"
                + "\"livemode\":true}").orElseThrow();

        assertEquals(new WebhookBody("evt_1", "charge.succeeded", "ch_1", "pay-1", "2027-03-10T11:59:00Z", null), body);
        assertEquals(new WebhookBody(null, null, null, null, null, null), parse("{}").orElseThrow());
    }

    @ParameterizedTest(name = "AC-16: тело {0} — не JSON-объект")
    @ValueSource(strings = {"not json", "[]", "", "null", "\"text\"", "42", "{\"eventId\":"})
    void rejectsAnythingButObject(String body) {
        assertTrue(parse(body).isEmpty());
    }
}
