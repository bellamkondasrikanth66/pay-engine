package com.payengine.fraud.activity;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class PaymentOutcomeTest {

    @ParameterizedTest
    @ValueSource(strings = {"INSUFFICIENT_FUNDS", "ACCOUNT_FROZEN", "ACCOUNT_NOT_FOUND", "LEDGER_ACCOUNT_NOT_FOUND",
            "CURRENCY_MISMATCH", "BALANCE_LIMIT_EXCEEDED"})
    void financialRefusalsCount(String reason) {
        assertThat(PaymentOutcome.REJECTED.isQualifyingFailure(reason)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ACCOUNT_SERVICE_UNAVAILABLE", "LEDGER_SERVICE_UNAVAILABLE", "LEDGER_BUSY",
            "LEDGER_REQUEST_INVALID", "PAYMENT_DECLINED", "REVIEW_REJECTED",
            "ADDED_LATER"})
    void outagesDefectsAndBlockedPaymentsDoNotCount(String reason) {
        assertThat(PaymentOutcome.REJECTED.isQualifyingFailure(reason)).isFalse();
        assertThat(PaymentOutcome.FAILED.isQualifyingFailure(reason)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"PAYMENT_INITIATED", "PAYMENT_PENDING_CONFIRMATION", "PAYMENT_MANUAL_REVIEW",
            "PAYMENT_FRAUD_REVIEW", "PAYMENT_REVIEW_APPROVED",
            "PAYMENT_REVIEW_REJECTED", "REFUND_COMPLETED", "REFUND_REJECTED", "ADDED_LATER"})
    void unfinishedPaymentsAndRefundsHaveNoOutcome(String eventType) {
        assertThat(PaymentOutcome.ofEvent(eventType)).isEmpty();
    }

    @Test
    void successIsNeverAFailure() {
        assertThat(PaymentOutcome.COMPLETED.isQualifyingFailure("INSUFFICIENT_FUNDS")).isFalse();
    }
}
