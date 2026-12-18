package com.example.billing.application;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Webhook body reader for the in-memory stand: {@code key=value} pairs separated by {@code &}; the literal body
 * {@code not-an-object} reads as no object. Keeps application tests free of JSON.
 */
public final class StubWebhookBodyParser implements WebhookBodyParser {

    @Override
    public Optional<WebhookBody> parse(byte[] body) {
        String text = new String(body, StandardCharsets.UTF_8);
        if ("not-an-object".equals(text)) {
            return Optional.empty();
        }
        Map<String, String> fields = new LinkedHashMap<>();
        Arrays.stream(text.split("&"))
                .map(pair -> pair.split("=", 2))
                .filter(pair -> pair.length == 2)
                .forEach(pair -> fields.put(pair[0], pair[1]));
        return Optional.of(new WebhookBody(fields.get("eventId"), fields.get("type"), fields.get("chargeId"),
                fields.get("merchantReference"), fields.get("occurredAt"), fields.get("declineCode")));
    }
}
