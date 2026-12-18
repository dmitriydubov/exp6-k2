package com.example.billing.adapter.gateway;

import com.example.billing.application.GatewayReplies;
import com.example.billing.application.GatewayReply;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * Classifies gateway HTTP responses. Creation: {@code 201} with a readable body is the result, {@code 400},
 * {@code 409} and {@code 422} are refusals, anything else is a temporary failure. Status query: {@code 200} with a
 * readable body is the result, {@code 404} means the gateway never created the operation, anything else is a
 * temporary failure.
 */
final class GatewayResponses {

    private static final int OK = 200;
    private static final int CREATED = 201;
    private static final int NOT_FOUND = 404;
    private static final Set<Integer> REFUSALS = Set.of(400, 409, 422);

    private GatewayResponses() {
    }

    static <T> GatewayReply<T> ofCreation(int status, byte[] body, Function<byte[], Optional<T>> reader) {
        if (status == CREATED) {
            return readable(body, reader);
        }
        return REFUSALS.contains(status) ? GatewayReplies.rejected(status) : GatewayReplies.unavailable();
    }

    static <T> GatewayReply<T> ofLookup(int status, byte[] body, Function<byte[], Optional<T>> reader) {
        if (status == OK) {
            return readable(body, reader);
        }
        return status == NOT_FOUND ? GatewayReplies.notFound() : GatewayReplies.unavailable();
    }

    private static <T> GatewayReply<T> readable(byte[] body, Function<byte[], Optional<T>> reader) {
        return reader.apply(body).map(GatewayReplies::accepted).orElseGet(GatewayReplies::unavailable);
    }
}
