package com.payengine.payment.payment;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.payengine.payment.money.Currency;
import com.payengine.payment.money.Money;
import com.payengine.payment.workflow.Cause;
import com.payengine.payment.workflow.Lease;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static com.payengine.payment.payment.PaymentStatus.COMPLETED;
import static com.payengine.payment.payment.PaymentStatus.FAILED;
import static com.payengine.payment.payment.PaymentStatus.FRAUD_REVIEW;
import static com.payengine.payment.payment.PaymentStatus.INITIATED;
import static com.payengine.payment.payment.PaymentStatus.MANUAL_REVIEW;
import static com.payengine.payment.payment.PaymentStatus.PENDING_CONFIRMATION;
import static com.payengine.payment.payment.PaymentStatus.PROCESSING;
import static com.payengine.payment.payment.PaymentStatus.REFUNDED;
import static com.payengine.payment.payment.PaymentStatus.REFUND_PENDING;
import static com.payengine.payment.payment.PaymentStatus.REJECTED;
import static com.payengine.payment.payment.PaymentStatus.RETRY_SCHEDULED;
import static com.payengine.payment.payment.PaymentStatus.VALIDATING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PaymentStatusTest {

    private static final Map<PaymentStatus, Set<PaymentStatus>> ALLOWED = Map.ofEntries(
            Map.entry(INITIATED, Set.of(VALIDATING, FAILED, FRAUD_REVIEW)),
            Map.entry(VALIDATING, Set.of(PROCESSING, REJECTED, RETRY_SCHEDULED, FAILED, FRAUD_REVIEW)),
            Map.entry(PROCESSING,
                    Set.of(COMPLETED, REJECTED, FAILED, RETRY_SCHEDULED, PENDING_CONFIRMATION, MANUAL_REVIEW)),
            Map.entry(RETRY_SCHEDULED, Set.of(VALIDATING, FAILED, FRAUD_REVIEW)),
            Map.entry(PENDING_CONFIRMATION, Set.of(COMPLETED, MANUAL_REVIEW)),
            Map.entry(COMPLETED, Set.of(REFUND_PENDING)),
            Map.entry(REFUND_PENDING, Set.of(REFUNDED, COMPLETED, MANUAL_REVIEW)),
            Map.entry(REJECTED, Set.of()),
            Map.entry(FAILED, Set.of()),
            Map.entry(REFUNDED, Set.of()),
            Map.entry(MANUAL_REVIEW, Set.of(COMPLETED, REFUNDED)),
            Map.entry(FRAUD_REVIEW, Set.of(VALIDATING, REJECTED)));

    @ParameterizedTest
    @EnumSource
    void allowsExactlyTheDocumentedChanges(PaymentStatus status) {
        assertThat(status.next()).isEqualTo(ALLOWED.get(status));
    }

    @Test
    void refusesInvalidChangeAndKeepsTheStatus() {
        Cause cause = Cause.of(Instant.now(), "Test");
        Payment payment = new Payment(UUID.randomUUID(), UUID.randomUUID(),
                Money.ofPayment(new BigDecimal("1.00")), Currency.USD, null, null,
                new Lease(UUID.randomUUID(), Instant.now()), cause, null);

        assertThatThrownBy(() -> payment.startRefund(cause)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cannot change from INITIATED to REFUND_PENDING");
        assertThat(payment.getStatus()).isEqualTo(INITIATED);
    }
}
