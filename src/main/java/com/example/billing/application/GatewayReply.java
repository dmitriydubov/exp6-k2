package com.example.billing.application;

import java.util.Optional;

/**
 * Classified answer of one gateway call; {@code receipt} is present for {@link GatewayReplyKind#ACCEPTED} only,
 * {@code httpStatus} is meaningful for {@link GatewayReplyKind#REJECTED} only.
 *
 * @param <T> receipt type
 */
public record GatewayReply<T>(
        GatewayReplyKind kind,
        Optional<T> receipt,
        int httpStatus
) {
}
