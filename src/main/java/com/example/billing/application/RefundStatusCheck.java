package com.example.billing.application;

import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundStatus;
import java.util.Optional;

/**
 * Status query of a stuck refund.
 */
public class RefundStatusCheck implements StuckRecordCheck<Refund> {

    private final RefundLedger ledger;
    private final PaymentGateway gateway;

    public RefundStatusCheck(RefundLedger ledger, PaymentGateway gateway) {
        this.ledger = ledger;
        this.gateway = gateway;
    }

    @Override
    public Optional<SettlementResult<Refund>> checkStatus(Refund stuck) {
        return RefundResolutions.of(gateway.findRefund(stuck.id()))
                .map(resolution -> ledger.settle(stuck, resolution));
    }

    @Override
    public boolean succeeded(Refund settled) {
        return settled.status() == RefundStatus.SUCCEEDED;
    }
}
