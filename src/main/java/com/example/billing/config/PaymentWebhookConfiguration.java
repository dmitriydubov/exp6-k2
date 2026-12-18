package com.example.billing.config;

import com.example.billing.adapter.gateway.JacksonWebhookBodyParser;
import com.example.billing.adapter.web.WebhookBodyReader;
import com.example.billing.application.GatewayEventRepository;
import com.example.billing.application.GatewayWebhookService;
import com.example.billing.application.PaymentLedger;
import com.example.billing.application.PaymentRepository;
import com.example.billing.application.WebhookLedger;
import com.example.billing.application.WebhookSignatureVerifier;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires the gateway webhook: body size limit, signature check with the configured secret, body parser and the
 * transactional step.
 */
@Configuration
public class PaymentWebhookConfiguration {

    private final Clock clock;

    public PaymentWebhookConfiguration(Clock clock) {
        this.clock = clock;
    }

    @Bean
    public WebhookLedger webhookLedger(GatewayEventRepository events, PaymentRepository payments, PaymentLedger ledger) {
        return new WebhookLedger(events, payments, ledger, clock);
    }

    @Bean
    public GatewayWebhookService gatewayWebhookService(GatewayProperties gateway, WebhookLedger webhookLedger) {
        WebhookSignatureVerifier verifier =
                new WebhookSignatureVerifier(gateway.webhookSecret(), gateway.signatureTolerance(), clock);
        return new GatewayWebhookService(verifier, new JacksonWebhookBodyParser(), webhookLedger);
    }

    @Bean
    public WebhookBodyReader webhookBodyReader(GatewayProperties gateway) {
        return new WebhookBodyReader(gateway.webhookMaxBodySize());
    }
}
