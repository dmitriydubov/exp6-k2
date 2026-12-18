package com.example.billing.application;

import java.time.Instant;
import java.util.List;

/**
 * Checks at most {@value #BATCH_LIMIT} stuck records of one kind, the oldest first, one gateway query each.
 *
 * @param <T> record type
 */
public class StuckRecordReconciler<T> {

    static final int BATCH_LIMIT = 100;

    private final StuckRecords<T> records;
    private final StuckRecordCheck<T> check;

    public StuckRecordReconciler(StuckRecords<T> records, StuckRecordCheck<T> check) {
        this.records = records;
        this.check = check;
    }

    public List<ReconcileOutcome> reconcileCreatedUntil(Instant cutoff) {
        return records.findStuck(cutoff, BATCH_LIMIT).stream().map(this::reconcile).toList();
    }

    private ReconcileOutcome reconcile(T stuck) {
        return check.checkStatus(stuck).map(this::outcomeOf).orElse(ReconcileOutcome.STILL_PENDING);
    }

    private ReconcileOutcome outcomeOf(SettlementResult<T> result) {
        if (!result.applied()) {
            return ReconcileOutcome.CLOSED_ELSEWHERE;
        }
        return check.succeeded(result.record()) ? ReconcileOutcome.SUCCEEDED : ReconcileOutcome.FAILED;
    }
}
