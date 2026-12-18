package com.example.billing.adapter.gateway;

import com.example.billing.application.ChargeReceipt;
import com.example.billing.application.GatewayChargeStatus;
import com.example.billing.application.GatewayRefundStatus;
import com.example.billing.application.RefundReceipt;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads charge and refund bodies of the gateway; a body that does not parse, an unknown status, an empty identifier
 * or a text longer than its column gives no receipt.
 */
final class GatewayReceipts {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MAX_GATEWAY_TEXT = 200;

    private GatewayReceipts() {
    }

    static Optional<ChargeReceipt> charge(byte[] body) {
        return read(body, ChargeBody.class)
                .filter(parsed -> isIdentifier(parsed.chargeId()) && fitsColumn(declineCodeOf(parsed)))
                .flatMap(parsed -> statusOf(GatewayChargeStatus.class, parsed.status())
                        .map(status -> new ChargeReceipt(parsed.chargeId(), status, declineCodeOf(parsed))));
    }

    static Optional<RefundReceipt> refund(byte[] body) {
        return read(body, RefundBody.class)
                .filter(parsed -> isIdentifier(parsed.refundId()))
                .flatMap(parsed -> statusOf(GatewayRefundStatus.class, parsed.status())
                        .map(status -> new RefundReceipt(parsed.refundId(), status)));
    }

    private static <T> Optional<T> read(byte[] body, Class<T> type) {
        try {
            return Optional.ofNullable(JSON.readValue(body, type));
        } catch (JacksonException ex) {
            return Optional.empty();
        }
    }

    private static <E extends Enum<E>> Optional<E> statusOf(Class<E> type, String raw) {
        return Arrays.stream(type.getEnumConstants()).filter(status -> status.name().equals(raw)).findAny();
    }

    private static String declineCodeOf(ChargeBody parsed) {
        return Objects.requireNonNullElse(parsed.declineCode(), "");
    }

    private static boolean isIdentifier(String value) {
        return value != null && !value.isBlank() && fitsColumn(value);
    }

    private static boolean fitsColumn(String value) {
        return value.length() <= MAX_GATEWAY_TEXT;
    }

    record ChargeBody(String chargeId, String status, String declineCode) {
    }

    record RefundBody(String refundId, String status) {
    }
}
