package com.example.billing.adapter.gateway;

import com.example.billing.application.ChargeReceipt;
import com.example.billing.application.GatewayChargeStatus;
import com.example.billing.application.GatewayRefundStatus;
import com.example.billing.application.RefundReceipt;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads charge and refund bodies of the gateway; a body that does not parse, an unknown status, an empty identifier
 * or a text longer than its column gives no receipt.
 */
final class GatewayReceipts {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MAX_GATEWAY_TEXT = 200;
    private static final Set<String> CHARGE_STATUSES = namesOf(GatewayChargeStatus.values());
    private static final Set<String> REFUND_STATUSES = namesOf(GatewayRefundStatus.values());

    private GatewayReceipts() {
    }

    static Optional<ChargeReceipt> charge(byte[] body) {
        return read(body, ChargeBody.class)
                .filter(parsed -> isIdentifier(parsed.chargeId()) && CHARGE_STATUSES.contains(parsed.status()))
                .filter(parsed -> fitsColumn(Objects.requireNonNullElse(parsed.declineCode(), "")))
                .map(parsed -> new ChargeReceipt(parsed.chargeId(), GatewayChargeStatus.valueOf(parsed.status()),
                        Objects.requireNonNullElse(parsed.declineCode(), "")));
    }

    static Optional<RefundReceipt> refund(byte[] body) {
        return read(body, RefundBody.class)
                .filter(parsed -> isIdentifier(parsed.refundId()) && REFUND_STATUSES.contains(parsed.status()))
                .map(parsed -> new RefundReceipt(parsed.refundId(), GatewayRefundStatus.valueOf(parsed.status())));
    }

    private static <T> Optional<T> read(byte[] body, Class<T> type) {
        try {
            return Optional.ofNullable(JSON.readValue(body, type));
        } catch (JacksonException ex) {
            return Optional.empty();
        }
    }

    private static boolean isIdentifier(String value) {
        return value != null && !value.isBlank() && fitsColumn(value);
    }

    private static boolean fitsColumn(String value) {
        return value.length() <= MAX_GATEWAY_TEXT;
    }

    private static Set<String> namesOf(Enum<?>[] values) {
        return Arrays.stream(values).map(Enum::name).collect(Collectors.toUnmodifiableSet());
    }

    record ChargeBody(String chargeId, String status, String declineCode) {
    }

    record RefundBody(String refundId, String status) {
    }
}
