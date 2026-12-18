package com.example.billing.application;

/**
 * Accepts gateway webhooks: the signature is checked over the raw bytes before the body is read, then the event is
 * validated and applied.
 */
public class GatewayWebhookService {

    private final WebhookSignatureVerifier verifier;
    private final WebhookBodyParser parser;
    private final WebhookLedger ledger;

    public GatewayWebhookService(WebhookSignatureVerifier verifier, WebhookBodyParser parser, WebhookLedger ledger) {
        this.verifier = verifier;
        this.parser = parser;
        this.ledger = ledger;
    }

    public WebhookReceipt receive(String signatureHeader, byte[] body) {
        verifier.verify(signatureHeader, body);
        WebhookBody raw = parser.parse(body).orElseThrow(() -> BillingException.invalid("body"));
        ChargeEvent event = ChargeEventValidator.validate(raw);
        return new WebhookReceipt(event.eventId(), ledger.apply(event));
    }
}
