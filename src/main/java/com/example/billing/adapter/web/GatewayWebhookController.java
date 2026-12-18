package com.example.billing.adapter.web;

import com.example.billing.application.GatewayWebhookService;
import java.util.Objects;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * HTTP endpoint for gateway notifications. The body arrives as raw bytes with any content type, so the signature is
 * checked before anything parses it.
 */
@RestController
public class GatewayWebhookController {

    private static final byte[] NO_BODY = new byte[0];

    private final GatewayWebhookService webhooks;

    public GatewayWebhookController(GatewayWebhookService webhooks) {
        this.webhooks = webhooks;
    }

    @PostMapping("/api/payment-gateway/webhooks")
    public WebhookReceiptView receive(
            @RequestHeader(name = "Gateway-Signature", required = false) String signature,
            @RequestBody(required = false) byte[] body
    ) {
        return PaymentViewMapper.toWebhookView(webhooks.receive(signature, Objects.requireNonNullElse(body, NO_BODY)));
    }
}
