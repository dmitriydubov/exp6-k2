package com.example.billing.application;

import java.util.Optional;

/**
 * Reads the raw webhook body; empty when the body is not a JSON object.
 */
public interface WebhookBodyParser {

    Optional<WebhookBody> parse(byte[] body);
}
