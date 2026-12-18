package com.example.billing.application;

import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundStatus;
import com.example.billing.domain.Resolution;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;

/**
 * Closes payments and refunds stuck in {@code PENDING} longer than {@code stuckAfter}: one status query per record
 * outside any transaction, payments first, at most {@value #BATCH_LIMIT} of each per run.
 */
public class ReconciliationService {

    static final int BATCH_LIMIT = 100;

    private final PaymentRepository payments;
    private final RefundRepository refunds;
    private final PaymentLedger paymentLedger;
    private final RefundLedger refundLedger;
    private final PaymentGateway gateway;
    private final Duration stuckAfter;
    private final Clock clock;

    public ReconciliationService(
            PaymentRepository payments,
            RefundRepository refunds,
            PaymentLedger paymentLedger,
            RefundLedger refundLedger,
            PaymentGateway gateway,
            Duration stuckAfter,
            Clock clock
    ) {
        this.payments = payments;
        this.refunds = refunds;
        this.paymentLedger = paymentLedger;
        this.refundLedger = refundLedger;
        this.gateway = gateway;
        this.stuckAfter = stuckAfter;
        this.clock = clock;
    }

    public ReconciliationReport reconcile() {
        Instant cutoff = clock.instant().minus(stuckAfter);
        List<ReconcileOutcome> outcomes = new ArrayList<>();
        payments.findStuck(cutoff, BATCH_LIMIT).forEach(payment -> outcomes.add(reconcilePayment(payment)));
        refunds.findStuck(cutoff, BATCH_LIMIT).forEach(refund -> outcomes.add(reconcileRefund(refund)));
        return ReconcileOutcomes.report(outcomes);
    }

    private ReconcileOutcome reconcilePayment(Payment stuck) {
        return ChargeResolutions.ofStatusQuery(gateway.findCharge(stuck.id()))
                .map(resolution -> settlePayment(stuck, resolution))
                .orElse(ReconcileOutcome.STILL_PENDING);
    }

    private ReconcileOutcome settlePayment(Payment stuck, Resolution<PaymentStatus> resolution) {
        PaymentSettlement settlement = new PaymentSettlement(resolution, OptionalInt.empty(), clock.instant());
        return ReconcileOutcomes.ofPayment(paymentLedger.settle(stuck, settlement));
    }

    private ReconcileOutcome reconcileRefund(Refund stuck) {
        return RefundResolutions.ofStatusQuery(gateway.findRefund(stuck.id()))
                .map(resolution -> settleRefund(stuck, resolution))
                .orElse(ReconcileOutcome.STILL_PENDING);
    }

    private ReconcileOutcome settleRefund(Refund stuck, Resolution<RefundStatus> resolution) {
        return ReconcileOutcomes.ofRefund(refundLedger.settle(stuck, resolution));
    }
}
