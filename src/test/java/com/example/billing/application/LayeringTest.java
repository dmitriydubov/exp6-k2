package com.example.billing.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;

class LayeringTest {

    private static final Path MAIN = Path.of("src/main/java/com/example/billing");

    private static List<String> importsOf(String layer, String... forbidden) throws IOException {
        try (Stream<Path> files = Files.walk(MAIN.resolve(layer))) {
            return files.filter(path -> path.toString().endsWith(".java"))
                    .flatMap(LayeringTest::lines)
                    .filter(line -> line.startsWith("import ") && Arrays.stream(forbidden).anyMatch(line::contains))
                    .toList();
        }
    }

    private static Stream<String> lines(Path file) {
        try {
            return Files.readAllLines(file).stream();
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static boolean transactional(Class<?> type) {
        return Arrays.stream(type.getDeclaredMethods()).anyMatch(method -> method.isAnnotationPresent(Transactional.class));
    }

    @Test
    @DisplayName("AC-40: домен без Spring, Jackson, JDBC и HTTP; приложение без веба, RestClient и JSON шлюза")
    void layersKeepTheirDependencies() throws IOException {
        assertEquals(List.of(), importsOf("domain", "org.springframework", "tools.jackson", "java.sql", "java.net.http"));
        assertEquals(List.of(), importsOf("application", "org.springframework.web", "org.springframework.http",
                "tools.jackson", "java.net.http"));
    }

    @Test
    @DisplayName("AC-40: транзакции открывают только шаги записи — отдельные бины; оркестраторы и сверка без транзакций")
    void onlyWriteStepsAreTransactional() {
        for (Class<?> step : List.of(PaymentLedger.class, RefundLedger.class, WebhookLedger.class)) {
            assertTrue(transactional(step), step.getSimpleName());
        }
        for (Class<?> orchestrator : List.of(PaymentService.class, RefundService.class, ReconciliationService.class,
                GatewayWebhookService.class, OutboxRelay.class, PaymentStatusCheck.class, RefundStatusCheck.class)) {
            assertFalse(transactional(orchestrator), orchestrator.getSimpleName());
        }
    }
}
