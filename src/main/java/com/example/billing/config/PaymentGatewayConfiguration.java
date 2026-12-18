package com.example.billing.config;

import com.example.billing.adapter.gateway.GatewayHttpClients;
import com.example.billing.adapter.gateway.JacksonWebhookBodyParser;
import com.example.billing.adapter.gateway.RestClientPaymentGateway;
import com.example.billing.adapter.outbox.LoggingOutboxPublisher;
import com.example.billing.application.GatewayRetrier;
import com.example.billing.application.OutboxPublisher;
import com.example.billing.application.Pause;
import com.example.billing.application.RetryPolicy;
import com.example.billing.application.WebhookBodyParser;
import com.example.billing.application.WebhookSignatureVerifier;
import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires the gateway HTTP client with its timeouts and repeats, the webhook signature check and body reader, and the
 * outbox publisher.
 */
@Configuration
@EnableConfigurationProperties({GatewayProperties.class, PaymentProperties.class, OutboxProperties.class})
public class PaymentGatewayConfiguration {

    @Bean
    public RestClientPaymentGateway paymentGateway(GatewayProperties gateway) {
        return new RestClientPaymentGateway(
                GatewayHttpClients.restClient(gateway.baseUrl(), gateway.connectTimeout(), gateway.readTimeout()),
                gateway.currency());
    }

    @Bean
    public Pause gatewayPause() {
        return Thread::sleep;
    }

    @Bean
    public GatewayRetrier gatewayRetrier(GatewayProperties gateway, Pause gatewayPause) {
        return new GatewayRetrier(new RetryPolicy(gateway.maxAttempts(), gateway.initialBackoff()), gatewayPause);
    }

    @Bean
    public WebhookSignatureVerifier webhookSignatureVerifier(GatewayProperties gateway, Clock clock) {
        return new WebhookSignatureVerifier(gateway.webhookSecret(), gateway.signatureTolerance(), clock);
    }

    @Bean
    public WebhookBodyParser webhookBodyParser() {
        return new JacksonWebhookBodyParser();
    }

    @Bean
    public OutboxPublisher outboxPublisher() {
        return new LoggingOutboxPublisher();
    }
}
