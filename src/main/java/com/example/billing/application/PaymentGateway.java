package com.example.billing.application;

import com.example.billing.domain.Payment;
import com.example.billing.domain.Refund;

/**
 * External payment gateway: one call per method, no retries.
 */
public interface PaymentGateway {

    GatewayReply<ChargeReceipt> charge(Payment payment);

    GatewayReply<RefundReceipt> refund(Refund refund, String chargeId);

    GatewayReply<ChargeReceipt> findCharge(String paymentId);

    GatewayReply<RefundReceipt> findRefund(String refundId);
}
