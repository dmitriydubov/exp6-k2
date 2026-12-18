package com.example.billing.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("risk-time")
class ApplicationPropertiesTest {

    private static Properties applicationProperties() throws IOException {
        Properties properties = new Properties();
        try (InputStream in = ApplicationPropertiesTest.class.getResourceAsStream("/application.properties")) {
            properties.load(in);
        }
        return properties;
    }

    @Test
    @DisplayName("AC-33: application.properties — свойства шлюза, сверки и публикации с умолчаниями ТЗ, "
            + "секрет из переменной окружения, предел тела вебхука 64KB")
    void defaultsMatchSpecification() throws IOException {
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("billing.gateway.base-url", "http://localhost:8099");
        expected.put("billing.gateway.connect-timeout", "PT1S");
        expected.put("billing.gateway.read-timeout", "PT2S");
        expected.put("billing.gateway.max-attempts", "3");
        expected.put("billing.gateway.initial-backoff", "PT0.2S");
        expected.put("billing.gateway.currency", "USD");
        expected.put("billing.gateway.webhook-secret", "${BILLING_GATEWAY_WEBHOOK_SECRET:local-dev-secret}");
        expected.put("billing.gateway.signature-tolerance", "PT5M");
        expected.put("billing.gateway.webhook-max-body-size", "64KB");
        expected.put("billing.payments.stuck-after", "PT15M");
        expected.put("billing.payments.reconcile-interval", "PT1M");
        expected.put("billing.outbox.publish-interval", "PT1S");
        Properties properties = applicationProperties();

        expected.forEach((name, value) -> assertEquals(value, properties.getProperty(name), name));
    }

    @Test
    @DisplayName("AC-32: схема — миграции Flyway: V1 побайтно равна прежнему schema.sql, schema.sql удалён, init.mode=never")
    void schemaMovedToFlyway() throws IOException, NoSuchAlgorithmException {
        byte[] baseline = Files.readAllBytes(Path.of("src/main/resources/db/migration/V1__baseline.sql"));
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(baseline));

        assertEquals("3290521059f56dc874ea0d44d85027f6cd0d943bbb8fc932dd24be8bad0145e7", digest);
        assertFalse(Files.exists(Path.of("src/main/resources/schema.sql")));
        assertEquals("never", applicationProperties().getProperty("spring.sql.init.mode"));
    }
}
