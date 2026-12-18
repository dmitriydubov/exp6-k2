package com.example.billing.application;

import com.example.billing.domain.Money;
import com.example.billing.domain.Payment;
import com.example.billing.domain.PaymentLifecycle;
import com.example.billing.domain.Refund;
import com.example.billing.domain.RefundLifecycle;
import com.example.billing.domain.RefundStatus;
import com.example.billing.domain.Resolution;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import org.springframework.transaction.annotation.Transactional;

/**
 * Transactional write steps of a refund: recording it as pending within the refundable balance and recording its
 * outcome with the payment totals, outbox and audit. Each step starts by locking the payment row.
 */
public class RefundLedger {

    private static final String ENTITY_PAYMENT = "PAYMENT";

    private final PaymentRepository payments;
    private final RefundRepository refunds;
    private final OutboxService outbox;
    private final AuditService audit;
    private final IdGenerator ids;
    private final Clock clock;

    public RefundLedger(
            PaymentRepository payments,
            RefundRepository refunds,
            OutboxService outbox,
            AuditService audit,
            IdGenerator ids,
            Clock clock
    ) {
        this.payments = payments;
        this.refunds = refunds;
        this.outbox = outbox;
        this.audit = audit;
        this.ids = ids;
        this.clock = clock;
    }

    @Transactional
    public RefundOpening open(String paymentId, String idempotencyKey, Money amount) {
        Payment payment = payments.lockById(paymentId).orElseThrow(() -> BillingException.notFound(paymentId));
        Optional<Refund> existing = refunds.findByIdempotencyKey(paymentId, idempotencyKey);
        if (existing.isPresent()) {
            return replay(existing.get(), payment, amount);
        }
        ensureRefundable(payment, amount);
        Instant now = clock.instant();
        Refund pending = new Refund(ids.nextId(), payment.id(), idempotencyKey, amount, RefundStatus.PENDING,
                null, null, now, now);
        refunds.insert(pending);
        return new RefundOpening(pending, payment.chargeId(), false);
    }

    @Transactional
    public SettlementResult<Refund> settle(Refund snapshot, Resolution<RefundStatus> resolution) {
        Payment payment = payments.lockById(snapshot.paymentId()).orElseThrow();
        Refund resolved = RefundLifecycle.resolve(snapshot, resolution, clock.instant());
        if (!refunds.transitionPending(resolved)) {
            return new SettlementResult<>(refunds.findById(snapshot.id()).orElseThrow(), false);
        }
        if (resolved.status() == RefundStatus.SUCCEEDED) {
            recordRefunded(payment, resolved);
        }
        return new SettlementResult<>(resolved, true);
    }

    private static RefundOpening replay(Refund existing, Payment payment, Money amount) {
        if (!existing.amount().equals(amount)) {
            throw BillingException.conflict("IDEMPOTENCY_CONFLICT", existing.idempotencyKey());
        }
        return new RefundOpening(existing, payment.chargeId(), true);
    }

    private void ensureRefundable(Payment payment, Money amount) {
        if (!PaymentLifecycle.isRefundable(payment)) {
            throw BillingException.unprocessable("PAYMENT_NOT_REFUNDABLE", payment.status().name());
        }
        Money balance = PaymentLifecycle.refundableBalance(payment, refunds.sumPending(payment.id()));
        if (amount.compareTo(balance) > 0) {
            throw BillingException.unprocessable("REFUND_EXCEEDS_PAYMENT", balance.toString());
        }
    }

    private void recordRefunded(Payment payment, Refund refund) {
        Payment refunded = PaymentLifecycle.applyRefund(payment, refund.amount(), clock.instant());
        payments.saveRefundTotals(refunded);
        outbox.append(ENTITY_PAYMENT, payment.id(), "PAYMENT_REFUNDED", PaymentEvents.paymentRefunded(refunded, refund));
        audit.append(ENTITY_PAYMENT, payment.id(), "PAYMENT_REFUNDED", PaymentEvents.refundedAudit(refunded, refund));
    }
}
