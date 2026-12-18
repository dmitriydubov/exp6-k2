package com.example.billing.adapter.web;

import com.example.billing.application.GatewayWebhookService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * HTTP endpoint for gateway notifications. The body arrives as raw bytes with any content type and within a size
 * limit, so the size is checked first and the signature before anything parses the body.
 */
@RestController
public class GatewayWebhookController {

    private final GatewayWebhookService webhooks;
    private final WebhookBodyReader bodyReader;

    public GatewayWebhookController(GatewayWebhookService webhooks, WebhookBodyReader bodyReader) {
        this.webhooks = webhooks;
        this.bodyReader = bodyReader;
    }

    @PostMapping("/api/payment-gateway/webhooks")
    public WebhookReceiptView receive(
            @RequestHeader(name = "Gateway-Signature", required = false) String signature,
            HttpServletRequest request
    ) {
        return PaymentViewMapper.toWebhookView(webhooks.receive(signature, bodyReader.read(request)));
    }
}
