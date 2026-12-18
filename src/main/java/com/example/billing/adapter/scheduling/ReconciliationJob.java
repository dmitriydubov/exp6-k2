package com.example.billing.adapter.scheduling;

import com.example.billing.application.ReconciliationService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Runs the reconciliation of stuck payments and refunds every {@code billing.payments.reconcile-interval}; the first
 * run comes one interval after start.
 */
@Component
public class ReconciliationJob {

    private final ReconciliationService reconciliation;

    public ReconciliationJob(ReconciliationService reconciliation) {
        this.reconciliation = reconciliation;
    }

    @Scheduled(fixedDelayString = "${billing.payments.reconcile-interval}",
            initialDelayString = "${billing.payments.reconcile-interval}")
    public void run() {
        reconciliation.reconcile();
    }
}
