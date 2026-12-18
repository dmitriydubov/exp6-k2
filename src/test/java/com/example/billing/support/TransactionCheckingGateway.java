package com.example.billing.support;

import com.example.billing.application.ChargeReceipt;
import com.example.billing.application.GatewayReply;
import com.example.billing.application.PaymentGateway;
import com.example.billing.application.RefundReceipt;
import com.example.billing.domain.Payment;
import com.example.billing.domain.Refund;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Wraps the real gateway client and records every call with the presence of a database transaction on its thread.
 */
public final class TransactionCheckingGateway implements PaymentGateway {

    /** One gateway call. */
    public record Call(String operation, String reference, boolean inTransaction) {
    }

    private final PaymentGateway delegate;
    private final List<Call> calls = new CopyOnWriteArrayList<>();

    public TransactionCheckingGateway(PaymentGateway delegate) {
        this.delegate = delegate;
    }

    @Override
    public GatewayReply<ChargeReceipt> charge(Payment payment) {
        return recorded("charge", payment.id(), () -> delegate.charge(payment));
    }

    @Override
    public GatewayReply<RefundReceipt> refund(Refund refund, String chargeId) {
        return recorded("refund", refund.id(), () -> delegate.refund(refund, chargeId));
    }

    @Override
    public GatewayReply<ChargeReceipt> findCharge(String paymentId) {
        return recorded("findCharge", paymentId, () -> delegate.findCharge(paymentId));
    }

    @Override
    public GatewayReply<RefundReceipt> findRefund(String refundId) {
        return recorded("findRefund", refundId, () -> delegate.findRefund(refundId));
    }

    public List<Call> calls() {
        return List.copyOf(calls);
    }

    public void reset() {
        calls.clear();
    }

    private <T> GatewayReply<T> recorded(String operation, String reference, Supplier<GatewayReply<T>> call) {
        calls.add(new Call(operation, reference, TransactionSynchronizationManager.isActualTransactionActive()));
        return call.get();
    }
}
