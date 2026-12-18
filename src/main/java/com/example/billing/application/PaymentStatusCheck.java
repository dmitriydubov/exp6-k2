package com.example.billing.application;

import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentStatus;
import java.time.Clock;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Status query of a stuck payment: a succeeded charge pays the invoice at the moment of the check.
 */
public class PaymentStatusCheck implements StuckRecordCheck<Payment> {

    private final PaymentLedger ledger;
    private final PaymentGateway gateway;
    private final Clock clock;

    public PaymentStatusCheck(PaymentLedger ledger, PaymentGateway gateway, Clock clock) {
        this.ledger = ledger;
        this.gateway = gateway;
        this.clock = clock;
    }

    @Override
    public Optional<SettlementResult<Payment>> checkStatus(Payment stuck) {
        return Optional.of(ChargeResolutions.of(gateway.findCharge(stuck.id())))
                .filter(resolution -> resolution.status() != PaymentStatus.PENDING)
                .map(resolution -> new PaymentSettlement(resolution, OptionalInt.empty(), clock.instant()))
                .map(settlement -> ledger.settle(stuck, settlement));
    }

    @Override
    public boolean succeeded(Payment settled) {
        return settled.status() == PaymentStatus.SUCCEEDED;
    }
}
