package com.example.billing.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.domain.OutboxEvent;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("risk-order")
@Tag("risk-time")
class OutboxRelayTest {

    private static List<String> ids(List<OutboxRecord> records) {
        return records.stream().map(r -> r.event().id()).toList();
    }

    @Test
    @DisplayName("AC-30: публикация в порядке seq с published_at из часов; сбой порта останавливает партию, следующий прогон продолжает")
    void publishesInOrderAndResumesAfterFailure() {
        PaymentTestFixture fx = new PaymentTestFixture();
        for (String type : List.of("A", "B", "C")) {
            fx.outboxService.append("PAYMENT", "p-" + type, "EVENT_" + type, Map.of("k", type));
        }
        List<String> written = fx.outboxEvents().stream().map(OutboxEvent::id).toList();
        fx.publisher.failOnceOn(written.get(1));
        Instant firstRun = Instant.parse("2027-03-10T12:00:01Z");
        fx.setNow(firstRun);

        assertThrows(IllegalStateException.class, fx.relay::publishPending);

        assertEquals(List.of(written.get(0)), ids(fx.publisher.published()));
        assertEquals(Map.of(written.get(0), firstRun), fx.outbox.publishedAt());
        Instant secondRun = Instant.parse("2027-03-10T12:00:02Z");
        fx.setNow(secondRun);

        fx.relay.publishPending();

        assertEquals(written, ids(fx.publisher.published()));
        assertEquals(List.of(1L, 2L, 3L), fx.publisher.published().stream().map(OutboxRecord::seq).toList());
        assertEquals(Map.of(written.get(0), firstRun, written.get(1), secondRun, written.get(2), secondRun),
                fx.outbox.publishedAt());
        fx.relay.publishPending();
        assertEquals(3, fx.publisher.published().size());
    }

    @Test
    @DisplayName("AC-30: партия не больше 100 событий за прогон")
    void batchIsLimited() {
        PaymentTestFixture fx = new PaymentTestFixture();
        for (int index = 0; index < 101; index++) {
            fx.outboxService.append("PAYMENT", "p-" + index, "PAYMENT_FAILED", Map.of());
        }

        fx.relay.publishPending();

        assertEquals(100, fx.publisher.published().size());
        assertEquals(1, fx.outbox.findUnpublished(10).size());
        assertTrue(fx.outbox.findUnpublished(10).get(0).event().aggregateId().endsWith("100"));
    }
}
