package com.example.billing.application;

/**
 * Class of a gateway answer: an explicit result, a refusal not worth repeating, an operation the gateway never
 * created, or a temporary failure with unknown outcome.
 */
public enum GatewayReplyKind {
    ACCEPTED,
    REJECTED,
    NOT_FOUND,
    UNAVAILABLE
}
