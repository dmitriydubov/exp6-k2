package com.example.billing.application;

/**
 * Result of checking one stuck record: closed by this run as succeeded or failed, still pending, or closed by
 * another path between the selection and the write.
 */
public enum ReconcileOutcome {
    SUCCEEDED,
    FAILED,
    STILL_PENDING,
    CLOSED_ELSEWHERE
}
