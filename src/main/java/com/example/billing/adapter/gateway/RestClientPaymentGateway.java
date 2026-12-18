package com.example.billing.adapter.gateway;

import com.example.billing.application.ChargeReceipt;
import com.example.billing.application.GatewayReplies;
import com.example.billing.application.GatewayReply;
import com.example.billing.application.GatewayReplyKind;
import com.example.billing.application.PaymentGateway;
import com.example.billing.application.RefundReceipt;
import com.example.billing.domain.Payment;
import com.example.billing.domain.Refund;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/**
 * HTTP client of the payment gateway on {@link RestClient}. Responses are classified inside {@code exchange}, so no
 * status handler throws; a timeout, a refused or broken connection arrive as {@link ResourceAccessException} and
 * count as a temporary failure. A temporary failure and a refusal are logged with the operation, the record
 * identifier and the HTTP status or the exception class; bodies are not logged.
 */
public class RestClientPaymentGateway implements PaymentGateway {

    private static final String CHARGES = "/v1/charges";
    private static final String REFUNDS = "/v1/refunds";
    private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    private static final Logger LOG = LoggerFactory.getLogger(RestClientPaymentGateway.class);

    private final RestClient client;
    private final String currency;

    public RestClientPaymentGateway(RestClient client, String currency) {
        this.client = client;
        this.currency = currency;
    }

    @Override
    public GatewayReply<ChargeReceipt> charge(Payment payment) {
        ChargeRequestBody body = new ChargeRequestBody(payment.id(), payment.amount().toString(), currency,
                "Invoice " + payment.invoiceId());
        return create(CHARGES, payment.id(), body, GatewayReceipts::charge);
    }

    @Override
    public GatewayReply<RefundReceipt> refund(Refund refund, String chargeId) {
        RefundRequestBody body = new RefundRequestBody(chargeId, refund.id(), refund.amount().toString());
        return create(REFUNDS, refund.id(), body, GatewayReceipts::refund);
    }

    @Override
    public GatewayReply<ChargeReceipt> findCharge(String paymentId) {
        return lookup(CHARGES, paymentId, GatewayReceipts::charge);
    }

    @Override
    public GatewayReply<RefundReceipt> findRefund(String refundId) {
        return lookup(REFUNDS, refundId, GatewayReceipts::refund);
    }

    private <T> GatewayReply<T> create(String path, String key, Object body, Function<byte[], Optional<T>> reader) {
        String operation = "POST " + path;
        return guarded(operation, key, () -> client.post()
                .uri(path)
                .contentType(MediaType.APPLICATION_JSON)
                .header(IDEMPOTENCY_KEY, key)
                .body(body)
                .exchange((request, response) -> logged(operation, key, response.getStatusCode().value(),
                        GatewayResponses.ofCreation(response.getStatusCode().value(), response.getBody().readAllBytes(),
                                reader))));
    }

    private <T> GatewayReply<T> lookup(String path, String reference, Function<byte[], Optional<T>> reader) {
        String operation = "GET " + path;
        return guarded(operation, reference, () -> client.get()
                .uri(path + "?merchantReference={reference}", reference)
                .exchange((request, response) -> logged(operation, reference, response.getStatusCode().value(),
                        GatewayResponses.ofLookup(response.getStatusCode().value(), response.getBody().readAllBytes(),
                                reader))));
    }

    private static <T> GatewayReply<T> guarded(String operation, String reference, Supplier<GatewayReply<T>> call) {
        try {
            return call.get();
        } catch (ResourceAccessException ex) {
            LOG.warn("Gateway {} for {} failed: {}", operation, reference, ex.getClass().getSimpleName());
            return GatewayReplies.unavailable();
        }
    }

    private static <T> GatewayReply<T> logged(String operation, String reference, int status, GatewayReply<T> reply) {
        if (reply.kind() == GatewayReplyKind.UNAVAILABLE || reply.kind() == GatewayReplyKind.REJECTED) {
            LOG.warn("Gateway {} for {} answered HTTP {}: {}", operation, reference, status, reply.kind());
        }
        return reply;
    }
}
