package com.example.billing.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("risk-input-cost")
@Tag("risk-money")
@Tag("risk-storage")
class AmountValidatorTest {

    @ParameterizedTest(name = "AC-26: сумма {0} отвергается как amount")
    @ValueSource(strings = {"", "   ", "0.00", "0", "-1.00", "-0.00", "30.001", "abc", "1E+20000000", "1E-20000000",
        "0E-20000000", "1000000000000.00", "1000000000000", "1E+12", "1E+2147483647", "12E+2147483646",
        "1E+2147483648", "1E-2147483647"})
    void rejectsAmountsOutsideColumn(String raw) {
        BillingException refused = assertTimeoutPreemptively(Duration.ofSeconds(1),
                () -> assertThrows(BillingException.class, () -> AmountValidator.requirePositiveAmount(raw, "amount")));

        assertEquals("VALIDATION", refused.code());
        assertEquals("amount", refused.detail());
    }

    @Test
    @DisplayName("AC-26: сумма длиннее 64 символов и null отвергаются")
    void rejectsMissingAndLongText() {
        assertEquals("amount", assertThrows(BillingException.class,
                () -> AmountValidator.requirePositiveAmount(null, "amount")).detail());
        assertEquals("amount", assertThrows(BillingException.class,
                () -> AmountValidator.requirePositiveAmount("1" + "0".repeat(64), "amount")).detail());
    }

    @Test
    @DisplayName("AC-26: 0.01, 30, 30.10 и 999999999999.99 проходят как деньги с двумя знаками")
    void acceptsAmountsWithinColumn() {
        assertEquals("0.01", AmountValidator.requirePositiveAmount("0.01", "amount").toString());
        assertEquals("30.00", AmountValidator.requirePositiveAmount(" 30 ", "amount").toString());
        assertEquals("30.10", AmountValidator.requirePositiveAmount("30.100", "amount").toString());
        assertEquals("300.00", AmountValidator.requirePositiveAmount("3E+2", "amount").toString());
        assertEquals("999999999999.99", AmountValidator.requirePositiveAmount("999999999999.99", "amount").toString());
        assertEquals("999999999999.00", AmountValidator.requirePositiveAmount("999999999999", "amount").toString());
    }
}
