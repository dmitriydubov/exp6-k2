package com.example.billing.application;

import com.example.billing.domain.PaymentStatus;
import com.example.billing.domain.Resolution;
import java.time.Instant;
import java.util.OptionalInt;

/**
 * Outcome to record for a pending payment: the resolution, the number of charge calls when this path made them, and
 * the payment moment of the invoice when the charge succeeded.
 */
public record PaymentSettlement(
        Resolution<PaymentStatus> resolution,
        OptionalInt attempts,
        Instant paidAt
) {
}
