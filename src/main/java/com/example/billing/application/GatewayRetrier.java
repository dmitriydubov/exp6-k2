package com.example.billing.application;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * Repeats a gateway call after a temporary failure with exponential backoff, at most {@code maxAttempts} calls.
 * An interrupted pause restores the interrupt flag and stops the repeats with the outcome unknown.
 */
public class GatewayRetrier {

    private final RetryPolicy policy;
    private final Pause pause;

    public GatewayRetrier(RetryPolicy policy, Pause pause) {
        this.policy = policy;
        this.pause = pause;
    }

    public <T> Attempted<T> call(Supplier<GatewayReply<T>> gatewayCall) {
        int attempts = 1;
        GatewayReply<T> reply = gatewayCall.get();
        while (isRepeatable(reply, attempts) && pausedBeforeNext(attempts)) {
            attempts++;
            reply = gatewayCall.get();
        }
        return new Attempted<>(reply, attempts);
    }

    private boolean isRepeatable(GatewayReply<?> reply, int attempts) {
        return reply.kind() == GatewayReplyKind.UNAVAILABLE && attempts < policy.maxAttempts();
    }

    private boolean pausedBeforeNext(int attemptsMade) {
        Duration backoff = policy.initialBackoff().multipliedBy(1L << (attemptsMade - 1));
        try {
            pause.sleep(backoff);
            return true;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
