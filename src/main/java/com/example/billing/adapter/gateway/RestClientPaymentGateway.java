package com.example.billing.adapter.gateway;

import com.example.billing.application.ChargeReceipt;
import com.example.billing.application.GatewayReplies;
import com.example.billing.application.GatewayReply;
import com.example.billing.application.PaymentGateway;
import com.example.billing.application.RefundReceipt;
import com.example.billing.domain.Payment;
import com.example.billing.domain.Refund;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import org.springframework.http.MediaType;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/**
 * HTTP client of the payment gateway on {@link RestClient}. Responses are classified inside {@code exchange}, so no
 * status handler throws; a timeout, a refused or broken connection arrive as {@link ResourceAccessException} and
 * count as a temporary failure.
 */
public class RestClientPaymentGateway implements PaymentGateway {

    private static final String CHARGES = "/v1/charges";
    private static final String REFUNDS = "/v1/refunds";
    private static final String IDEMPOTENCY_KEY = "Idempotency-Key";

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
        return guarded(() -> client.post()
                .uri(path)
                .contentType(MediaType.APPLICATION_JSON)
                .header(IDEMPOTENCY_KEY, key)
                .body(body)
                .exchange((request, response) -> GatewayResponses.ofCreation(
                        response.getStatusCode().value(), response.getBody().readAllBytes(), reader)));
    }

    private <T> GatewayReply<T> lookup(String path, String reference, Function<byte[], Optional<T>> reader) {
        return guarded(() -> client.get()
                .uri(path + "?merchantReference={reference}", reference)
                .exchange((request, response) -> GatewayResponses.ofLookup(
                        response.getStatusCode().value(), response.getBody().readAllBytes(), reader)));
    }

    private static <T> GatewayReply<T> guarded(Supplier<GatewayReply<T>> call) {
        try {
            return call.get();
        } catch (ResourceAccessException ex) {
            return GatewayReplies.unavailable();
        }
    }
}
