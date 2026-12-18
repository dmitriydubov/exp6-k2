package com.example.billing.application;

import java.util.Optional;

/**
 * Factories of {@link GatewayReply}.
 */
public final class GatewayReplies {

    private static final int NO_STATUS = 0;

    private GatewayReplies() {
    }

    public static <T> GatewayReply<T> accepted(T receipt) {
        return new GatewayReply<>(GatewayReplyKind.ACCEPTED, Optional.of(receipt), NO_STATUS);
    }

    public static <T> GatewayReply<T> rejected(int httpStatus) {
        return new GatewayReply<>(GatewayReplyKind.REJECTED, Optional.empty(), httpStatus);
    }

    public static <T> GatewayReply<T> notFound() {
        return new GatewayReply<>(GatewayReplyKind.NOT_FOUND, Optional.empty(), NO_STATUS);
    }

    public static <T> GatewayReply<T> unavailable() {
        return new GatewayReply<>(GatewayReplyKind.UNAVAILABLE, Optional.empty(), NO_STATUS);
    }
}
