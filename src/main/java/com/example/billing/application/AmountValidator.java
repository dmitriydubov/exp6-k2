package com.example.billing.application;

import com.example.billing.domain.Money;
import java.math.BigDecimal;

/**
 * Parses a positive monetary amount that fits {@code NUMERIC(14, 2)}: at most 64 characters, at most 12 integer
 * digits checked before any rescaling (counted in {@code long}: an exponent near the {@code int} limit must not wrap
 * around), at most two significant decimals.
 */
public final class AmountValidator {

    private static final int MAX_TEXT_LENGTH = 64;
    private static final int MAX_INTEGER_DIGITS = 12;
    private static final int MAX_DECIMALS = 2;

    private AmountValidator() {
    }

    public static Money requirePositiveAmount(String raw, String field) {
        BigDecimal parsed = parseDecimal(InputValidator.requireBounded(raw, MAX_TEXT_LENGTH, field), field);
        BigDecimal fitting = requireColumnFit(parsed, field);
        if (fitting.signum() <= 0) {
            throw BillingException.invalid(field);
        }
        return Money.ofDecimal(fitting);
    }

    private static BigDecimal requireColumnFit(BigDecimal parsed, String field) {
        long integerDigits = (long) parsed.precision() - parsed.scale();
        if (integerDigits > MAX_INTEGER_DIGITS) {
            throw BillingException.invalid(field);
        }
        BigDecimal stripped = parsed.stripTrailingZeros();
        if (stripped.scale() > MAX_DECIMALS) {
            throw BillingException.invalid(field);
        }
        return stripped;
    }

    private static BigDecimal parseDecimal(String text, String field) {
        try {
            return new BigDecimal(text);
        } catch (NumberFormatException ex) {
            throw BillingException.invalid(field, ex);
        }
    }
}
