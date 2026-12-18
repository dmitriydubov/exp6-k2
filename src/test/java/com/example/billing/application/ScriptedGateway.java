package com.example.billing.application;

import com.example.billing.domain.Payment;
import com.example.billing.domain.Refund;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Gateway double: answers from per-operation scripts, then repeats the default answer; records every call.
 */
public final class ScriptedGateway implements PaymentGateway {

    public static final ChargeReceipt CHARGED = new ChargeReceipt("ch_1", GatewayChargeStatus.SUCCEEDED, "");
    public static final RefundReceipt REFUNDED = new RefundReceipt("re_1", GatewayRefundStatus.SUCCEEDED);

    private final Deque<GatewayReply<ChargeReceipt>> charges = new ArrayDeque<>();
    private final Deque<GatewayReply<RefundReceipt>> refunds = new ArrayDeque<>();
    private final Deque<GatewayReply<ChargeReceipt>> chargeLookups = new ArrayDeque<>();
    private final Deque<GatewayReply<RefundReceipt>> refundLookups = new ArrayDeque<>();
    private GatewayReply<ChargeReceipt> defaultCharge = GatewayReplies.accepted(CHARGED);
    private GatewayReply<RefundReceipt> defaultRefund = GatewayReplies.accepted(REFUNDED);
    private final List<String> calls = new ArrayList<>();

    @Override
    public GatewayReply<ChargeReceipt> charge(Payment payment) {
        calls.add("charge " + payment.id());
        return charges.isEmpty() ? defaultCharge : charges.poll();
    }

    @Override
    public GatewayReply<RefundReceipt> refund(Refund refund, String chargeId) {
        calls.add("refund " + refund.id() + " " + chargeId);
        return refunds.isEmpty() ? defaultRefund : refunds.poll();
    }

    @Override
    public GatewayReply<ChargeReceipt> findCharge(String paymentId) {
        calls.add("findCharge " + paymentId);
        return chargeLookups.isEmpty() ? GatewayReplies.unavailable() : chargeLookups.poll();
    }

    @Override
    public GatewayReply<RefundReceipt> findRefund(String refundId) {
        calls.add("findRefund " + refundId);
        return refundLookups.isEmpty() ? GatewayReplies.unavailable() : refundLookups.poll();
    }

    @SafeVarargs
    public final void scriptCharges(GatewayReply<ChargeReceipt>... replies) {
        charges.addAll(List.of(replies));
    }

    @SafeVarargs
    public final void scriptRefunds(GatewayReply<RefundReceipt>... replies) {
        refunds.addAll(List.of(replies));
    }

    @SafeVarargs
    public final void scriptChargeLookups(GatewayReply<ChargeReceipt>... replies) {
        chargeLookups.addAll(List.of(replies));
    }

    @SafeVarargs
    public final void scriptRefundLookups(GatewayReply<RefundReceipt>... replies) {
        refundLookups.addAll(List.of(replies));
    }

    public void alwaysCharge(GatewayReply<ChargeReceipt> reply) {
        this.defaultCharge = reply;
    }

    public void alwaysRefund(GatewayReply<RefundReceipt> reply) {
        this.defaultRefund = reply;
    }

    public List<String> calls() {
        return List.copyOf(calls);
    }
}
