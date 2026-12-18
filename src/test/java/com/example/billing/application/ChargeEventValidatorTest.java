package com.example.billing.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("risk-input-cost")
@Tag("risk-storage")
class ChargeEventValidatorTest {

    private static final WebhookBody VALID = new WebhookBody(" evt_1 ", "charge.declined", " ch_1 ", " pay-1 ",
            "2027-03-10T11:59:00Z", "card_declined");

    private static String invalidField(WebhookBody body) {
        BillingException refused = assertThrows(BillingException.class, () -> ChargeEventValidator.validate(body));
        assertEquals("VALIDATION", refused.code());
        return refused.detail();
    }

    private static WebhookBody with(int field, String value) {
        String[] values = {VALID.eventId(), VALID.type(), VALID.chargeId(), VALID.merchantReference(),
            VALID.occurredAt(), VALID.declineCode()};
        values[field] = value;
        return new WebhookBody(values[0], values[1], values[2], values[3], values[4], values[5]);
    }

    @Test
    @DisplayName("AC-16: корректное событие — поля после trim, тип и момент разобраны")
    void validEventIsTrimmedAndTyped() {
        ChargeEvent event = ChargeEventValidator.validate(VALID);

        assertEquals(new ChargeEvent("evt_1", ChargeEventType.DECLINED, "ch_1", "pay-1",
                Instant.parse("2027-03-10T11:59:00Z"), "card_declined"), event);
        assertEquals(ChargeEventType.SUCCEEDED,
                ChargeEventValidator.validate(with(1, "charge.succeeded")).type());
    }

    @Test
    @DisplayName("AC-16: type принимает ровно имена charge.succeeded и charge.declined")
    void eventTypesHaveWireNames() {
        assertEquals(List.of("charge.succeeded", "charge.declined"),
                java.util.Arrays.stream(ChargeEventType.values()).map(ChargeEventType::wireName).toList());
        for (ChargeEventType type : ChargeEventType.values()) {
            assertEquals(java.util.Optional.of(type), ChargeEventType.fromWireName(type.wireName()));
        }
        assertEquals(java.util.Optional.empty(), ChargeEventType.fromWireName(null));
    }

    @Test
    @DisplayName("AC-16: отсутствующее или пустое поле — его имя, первое в порядке eventId, type, chargeId, merchantReference, occurredAt")
    void firstMissingFieldIsReported() {
        List<String> names = List.of("eventId", "type", "chargeId", "merchantReference", "occurredAt");
        for (int field = 0; field < names.size(); field++) {
            assertEquals(names.get(field), invalidField(with(field, null)));
            assertEquals(names.get(field), invalidField(with(field, "")));
        }
        assertEquals("eventId", invalidField(new WebhookBody(null, null, null, null, null, null)));
        assertEquals("chargeId", invalidField(new WebhookBody("evt", "charge.succeeded", "  ", null, null, null)));
    }

    @Test
    @DisplayName("AC-16: неверный type, occurredAt, длинный eventId — 400 с именем поля")
    void wrongValuesAreReported() {
        assertEquals("type", invalidField(with(1, "charge.refunded")));
        assertEquals("type", invalidField(with(1, "CHARGE.SUCCEEDED")));
        assertEquals("occurredAt", invalidField(with(4, "2027-03-10")));
        assertEquals("occurredAt", invalidField(with(4, "2".repeat(10_000))));
        assertEquals("eventId", invalidField(with(0, "e".repeat(201))));
        assertEquals("chargeId", invalidField(with(2, "c".repeat(201))));
        assertEquals("merchantReference", invalidField(with(3, "m".repeat(201))));
        assertEquals("declineCode", invalidField(with(5, "d".repeat(201))));
    }

    @Test
    @DisplayName("AC-16: declineCode нет, null или пустой — принимается; 200 символов — граница")
    void declineCodeIsOptional() {
        assertEquals("", ChargeEventValidator.validate(with(5, null)).declineCode());
        assertEquals("", ChargeEventValidator.validate(with(5, "")).declineCode());
        assertEquals("d".repeat(200), ChargeEventValidator.validate(with(5, "d".repeat(200))).declineCode());
        assertEquals("e".repeat(200), ChargeEventValidator.validate(with(0, "e".repeat(200))).eventId());
    }
}
