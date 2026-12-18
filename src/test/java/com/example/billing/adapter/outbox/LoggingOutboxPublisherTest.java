package com.example.billing.adapter.outbox;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.application.OutboxRecord;
import com.example.billing.domain.OutboxEvent;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class LoggingOutboxPublisherTest {

    @Test
    @DisplayName("AC-30: адаптер публикации пишет строку лога с id, seq, eventType, агрегатом и payload")
    void logsPublishedEvent(CapturedOutput output) {
        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("paymentId", "pay-9");
        payload.put("reason", "DECLINED:card_declined");
        OutboxEvent event = new OutboxEvent("evt-42", "PAYMENT", "pay-9", "PAYMENT_FAILED", payload,
                Instant.parse("2027-03-10T12:00:00Z"));

        new LoggingOutboxPublisher().publish(new OutboxRecord(17L, event));

        assertTrue(output.getOut().contains("Outbox event published: id=evt-42, seq=17, eventType=PAYMENT_FAILED, "
                + "aggregateType=PAYMENT, aggregateId=pay-9, "
                + "payload={\"paymentId\":\"pay-9\",\"reason\":\"DECLINED:card_declined\"}"), output.getOut());
    }
}
