package com.example.billing.application;

import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundStatus;
import java.util.Collections;
import java.util.List;

/**
 * Counts of a reconciliation run from the results of its records.
 */
public final class ReconcileOutcomes {

    private ReconcileOutcomes() {
    }

    public static ReconcileOutcome ofPayment(SettlementResult<Payment> result) {
        if (!result.applied()) {
            return ReconcileOutcome.CLOSED_ELSEWHERE;
        }
        return result.record().status() == PaymentStatus.SUCCEEDED ? ReconcileOutcome.SUCCEEDED : ReconcileOutcome.FAILED;
    }

    public static ReconcileOutcome ofRefund(SettlementResult<Refund> result) {
        if (!result.applied()) {
            return ReconcileOutcome.CLOSED_ELSEWHERE;
        }
        return result.record().status() == RefundStatus.SUCCEEDED ? ReconcileOutcome.SUCCEEDED : ReconcileOutcome.FAILED;
    }

    public static ReconciliationReport report(List<ReconcileOutcome> outcomes) {
        return new ReconciliationReport(
                outcomes.size(),
                Collections.frequency(outcomes, ReconcileOutcome.SUCCEEDED),
                Collections.frequency(outcomes, ReconcileOutcome.FAILED),
                Collections.frequency(outcomes, ReconcileOutcome.STILL_PENDING)
        );
    }
}
