package com.example.billing.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.billing.adapter.gateway.RestClientPaymentGateway;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Running service over HTTP with its own in-memory database, the gateway stub and a clock standing at
 * 2027-03-10T12:00:00Z. Every gateway call is checked for an open database transaction. A test class registers its
 * properties with {@link #registerProperties}.
 */
@Tag("no-mutate")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(PaymentApiSupport.TestBeans.class)
public abstract class PaymentApiSupport {

    public static final Instant T0 = Instant.parse("2027-03-10T12:00:00Z");
    public static final GatewayStub GATEWAY = GatewayStub.start();
    protected static final JsonMapper JSON = JsonMapper.builder().build();
    private static final HttpClient CLIENT = HttpClient.newHttpClient();

    @Autowired
    protected MutableClock clock;

    @Autowired
    protected JdbcClient jdbc;

    @Autowired
    protected TransactionCheckingGateway gatewayCalls;

    @Value("${local.server.port}")
    private int port;

    /**
     * Registers a database of its own, the stub address, short backoff, a long read timeout and an hourly
     * reconciliation, then the given overrides.
     */
    protected static void registerProperties(DynamicPropertyRegistry registry, Map<String, String> overrides) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("spring.datasource.url", "jdbc:h2:mem:payments-" + UUID.randomUUID()
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1");
        values.put("billing.gateway.base-url", GATEWAY.baseUrl());
        values.put("billing.gateway.initial-backoff", "PT0.01S");
        values.put("billing.gateway.read-timeout", "PT5S");
        values.put("billing.payments.reconcile-interval", "PT1H");
        values.putAll(overrides);
        values.forEach((name, value) -> registry.add(name, () -> value));
    }

    @BeforeEach
    void resetStand() {
        GATEWAY.reset();
        clock.set(T0);
        gatewayCalls.reset();
        for (String table : List.of("refunds", "payments", "outbox_events", "payment_gateway_events")) {
            jdbc.sql("DELETE FROM " + table).update();
        }
    }

    @AfterEach
    void noGatewayCallInsideTransaction() {
        GATEWAY.releaseHeldCharge();
        assertTrue(gatewayCalls.calls().stream().noneMatch(TransactionCheckingGateway.Call::inTransaction),
                gatewayCalls.calls().toString());
    }

    /** Open invoice S of 120.50: plan of 60.25 per seat, two seats from 2027-03-01. */
    protected Invoice openInvoice() {
        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        Answer plan = post("/api/plans", "{\"code\":\"PAY_M_" + suffix + "\",\"name\":\"Pay\",\"tier\":\"GROWTH\","
                + "\"cycle\":\"MONTHLY\",\"basePrice\":\"60.25\",\"includedUnits\":100,\"overageUnitPrice\":\"0.10\"}");
        assertEquals(201, plan.status());
        Answer account = post("/api/accounts", "{\"externalRef\":\"org-" + suffix + "\",\"name\":\"Org A\"}");
        String accountId = account.json().get("id").asString();
        Answer subscription = post("/api/subscriptions", "{\"accountId\":\"" + accountId + "\",\"planCode\":\"PAY_M_"
                + suffix + "\",\"seats\":2,\"startDate\":\"2027-03-01\"}");
        JsonNode invoice = subscription.json().get("initialInvoice");
        assertEquals("120.50", invoice.get("total").asString());
        return new Invoice(invoice.get("id").asString(), accountId,
                subscription.json().get("subscription").get("id").asString());
    }

    protected Answer pay(String invoiceId, String key) {
        return post("/api/invoices/" + invoiceId + "/payments", "{\"idempotencyKey\":\"" + key + "\"}");
    }

    protected Answer refund(String paymentId, String key, String amount) {
        return post("/api/payments/" + paymentId + "/refunds",
                "{\"idempotencyKey\":\"" + key + "\",\"amount\":\"" + amount + "\"}");
    }

    protected Answer webhook(String body, String signature) {
        return webhook(HttpRequest.BodyPublishers.ofString(body), signature);
    }

    /** Sends the body as a stream: the request carries no {@code Content-Length} and goes out chunked. */
    protected Answer webhookStreamed(String body, String signature) {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        return webhook(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(bytes)), signature);
    }

    private Answer webhook(HttpRequest.BodyPublisher body, String signature) {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri("/api/payment-gateway/webhooks"))
                .header("Content-Type", "application/json")
                .POST(body);
        if (signature != null) {
            request.header("Gateway-Signature", signature);
        }
        return send(request.build());
    }

    protected Answer post(String path, String body) {
        return send(HttpRequest.newBuilder(uri(path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build());
    }

    protected Answer get(String path) {
        return send(HttpRequest.newBuilder(uri(path)).GET().build());
    }

    protected List<Map<String, Object>> outbox(String aggregateId) {
        return jdbc.sql("SELECT * FROM outbox_events WHERE aggregate_id = :id ORDER BY seq")
                .param("id", aggregateId).query().listOfRows();
    }

    protected List<String> auditTypes(String entityType, String entityId) {
        return jdbc.sql("SELECT event_type FROM audit_events WHERE entity_type = :type AND entity_id = :id ORDER BY seq")
                .param("type", entityType).param("id", entityId).query(String.class).list();
    }

    protected int rows(String table) {
        return jdbc.sql("SELECT COUNT(*) FROM " + table).query(Integer.class).single();
    }

    protected static JsonNode json(Object text) {
        return JSON.readTree(String.valueOf(text));
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private static Answer send(HttpRequest request) {
        try {
            HttpResponse<String> response = CLIENT.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            String body = response.body();
            return new Answer(response.statusCode(), body.isEmpty() ? JSON.nullNode() : JSON.readTree(body));
        } catch (java.io.IOException ex) {
            throw new java.io.UncheckedIOException(ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }

    /** HTTP answer. */
    public record Answer(int status, JsonNode json) {

        public String text(String field) {
            JsonNode value = json.get(field);
            return value == null || value.isNull() ? null : value.asString();
        }
    }

    /** Invoice of the stand with its account and subscription. */
    public record Invoice(String id, String accountId, String subscriptionId) {
    }

    @TestConfiguration
    static class TestBeans {

        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(T0);
        }

        @Bean
        @Primary
        TransactionCheckingGateway transactionCheckingGateway(RestClientPaymentGateway paymentGateway) {
            return new TransactionCheckingGateway(paymentGateway);
        }
    }
}
