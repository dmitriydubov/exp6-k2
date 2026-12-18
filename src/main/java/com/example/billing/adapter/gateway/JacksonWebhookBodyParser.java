package com.example.billing.adapter.gateway;

import com.example.billing.application.WebhookBody;
import com.example.billing.application.WebhookBodyParser;
import java.util.Optional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads the gateway webhook body with Jackson; unknown fields are ignored, anything but a JSON object gives no body.
 */
public class JacksonWebhookBodyParser implements WebhookBodyParser {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Override
    public Optional<WebhookBody> parse(byte[] body) {
        try {
            return Optional.ofNullable(JSON.readValue(body, WebhookBody.class));
        } catch (JacksonException ex) {
            return Optional.empty();
        }
    }
}
