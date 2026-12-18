package com.example.billing.domain;

/**
 * Outcome the gateway reported for a pending payment or refund: the target status, the gateway's identifier of the
 * operation ({@code null} when the gateway gave none) and the failure reason ({@code null} unless the status is a
 * failure).
 *
 * @param <S> status type of the resolved record
 */
public record Resolution<S extends Enum<S>>(
        S status,
        String gatewayId,
        String failureReason
) {
}
