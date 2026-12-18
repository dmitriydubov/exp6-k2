package com.example.billing.application;

import com.example.billing.domain.Payment;
import com.example.billing.domain.Refund;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;

/**
 * Closes payments and refunds stuck in {@code PENDING} longer than {@code stuckAfter}: one status query per record
 * outside any transaction, payments first, at most 100 of each per run.
 */
public class ReconciliationService {

    private final StuckRecordReconciler<Payment> payments;
    private final StuckRecordReconciler<Refund> refunds;
    private final Duration stuckAfter;
    private final Clock clock;

    public ReconciliationService(
            StuckRecordReconciler<Payment> payments,
            StuckRecordReconciler<Refund> refunds,
            Duration stuckAfter,
            Clock clock
    ) {
        this.payments = payments;
        this.refunds = refunds;
        this.stuckAfter = stuckAfter;
        this.clock = clock;
    }

    public ReconciliationReport reconcile() {
        Instant cutoff = clock.instant().minus(stuckAfter);
        List<ReconcileOutcome> paymentOutcomes = payments.reconcileCreatedUntil(cutoff);
        List<ReconcileOutcome> outcomes = Stream.concat(paymentOutcomes.stream(),
                refunds.reconcileCreatedUntil(cutoff).stream()).toList();
        return new ReconciliationReport(
                outcomes.size(),
                Collections.frequency(outcomes, ReconcileOutcome.SUCCEEDED),
                Collections.frequency(outcomes, ReconcileOutcome.FAILED),
                Collections.frequency(outcomes, ReconcileOutcome.STILL_PENDING)
        );
    }
}
