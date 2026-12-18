package com.example.billing.application;

import java.time.Instant;
import java.util.Objects;

/**
 * Validates webhook fields in the order {@code eventId}, {@code type}, {@code chargeId}, {@code merchantReference},
 * {@code occurredAt}, {@code declineCode}; an empty string counts as an absent field, an absent decline code becomes
 * an empty string.
 */
public final class ChargeEventValidator {

    private static final int MAX_GATEWAY_TEXT = 200;

    private ChargeEventValidator() {
    }

    public static ChargeEvent validate(WebhookBody body) {
        String eventId = InputValidator.requireText(body.eventId(), "eventId");
        ChargeEventType type = ChargeEventType.fromWireName(body.type())
                .orElseThrow(() -> BillingException.invalid("type"));
        String chargeId = InputValidator.requireText(body.chargeId(), "chargeId");
        String merchantReference = InputValidator.requireText(body.merchantReference(), "merchantReference");
        Instant occurredAt = ScalarValidator.requireInstant(body.occurredAt(), "occurredAt");
        String declineCode = declineCodeOf(body.declineCode());
        return new ChargeEvent(eventId, type, chargeId, merchantReference, occurredAt, declineCode);
    }

    private static String declineCodeOf(String raw) {
        String code = Objects.requireNonNullElse(raw, "");
        if (code.length() > MAX_GATEWAY_TEXT) {
            throw BillingException.invalid("declineCode");
        }
        return code;
    }
}
