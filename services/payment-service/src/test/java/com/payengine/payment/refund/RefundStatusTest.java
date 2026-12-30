package com.payengine.payment.refund;

import java.util.Map;
import java.util.Set;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static com.payengine.payment.refund.RefundStatus.COMPLETED;
import static com.payengine.payment.refund.RefundStatus.FAILED;
import static com.payengine.payment.refund.RefundStatus.INITIATED;
import static com.payengine.payment.refund.RefundStatus.MANUAL_REVIEW;
import static com.payengine.payment.refund.RefundStatus.PENDING_CONFIRMATION;
import static com.payengine.payment.refund.RefundStatus.PROCESSING;
import static com.payengine.payment.refund.RefundStatus.REJECTED;
import static com.payengine.payment.refund.RefundStatus.RETRY_SCHEDULED;
import static org.assertj.core.api.Assertions.assertThat;

class RefundStatusTest {

    private static final Map<RefundStatus, Set<RefundStatus>> ALLOWED = Map.of(
            INITIATED, Set.of(PROCESSING, FAILED),
            PROCESSING, Set.of(COMPLETED, REJECTED, FAILED, RETRY_SCHEDULED, PENDING_CONFIRMATION, MANUAL_REVIEW),
            RETRY_SCHEDULED, Set.of(PROCESSING, FAILED),
            PENDING_CONFIRMATION, Set.of(COMPLETED, REJECTED, FAILED, MANUAL_REVIEW),
            COMPLETED, Set.of(),
            REJECTED, Set.of(),
            FAILED, Set.of(),
            MANUAL_REVIEW, Set.of());

    @ParameterizedTest
    @EnumSource
    void allowsExactlyTheDocumentedChanges(RefundStatus status) {
        assertThat(status.next()).isEqualTo(ALLOWED.get(status));
    }
}
