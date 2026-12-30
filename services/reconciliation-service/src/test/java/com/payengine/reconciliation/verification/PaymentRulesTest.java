package com.payengine.reconciliation.verification;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.payengine.reconciliation.projection.LedgerSnapshot;
import com.payengine.reconciliation.projection.PaymentStatus;
import com.payengine.reconciliation.projection.RefundSnapshot;
import com.payengine.reconciliation.projection.RefundStatus;
import com.payengine.reconciliation.support.TestPayment;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class PaymentRulesTest {

    private static final Instant NOW = Instant.parse("2026-01-01T10:00:00Z");

    private final TestPayment payment = TestPayment.completed("200.00", NOW);

    @Test
    void completedPaymentMatchesItsTransfer() {
        assertThat(compare(payment, payment.transfer())).isEqualTo(new Comparison(Outcome.MATCHED, List.of()));
    }

    @Test
    void refundedPaymentMatchesItsTransferAndReversal() {
        RefundSnapshot refund = payment.refund(RefundStatus.COMPLETED);

        assertThat(compare(payment, payment.transfer(), payment.reversal(refund)).outcome())
                .isEqualTo(Outcome.MATCHED);
    }

    @Test
    void refusedRefundBeforeTheSuccessfulOneIsNotMissingAnything() {
        payment.refund(RefundStatus.REJECTED);
        RefundSnapshot refund = payment.refund(RefundStatus.COMPLETED);

        assertThat(compare(payment, payment.transfer(), payment.reversal(refund)).outcome())
                .isEqualTo(Outcome.MATCHED);
    }

    @Test
    void completedPaymentWithoutTransferIsMissingItsPosting() {
        Discrepancy found = only(compare(payment));

        assertThat(found.type()).isEqualTo(DiscrepancyType.MISSING_LEDGER_POSTING);
        assertThat(found.severity()).isEqualTo(Severity.CRITICAL);
        assertThat(found.itemId()).isEqualTo(payment.id);
        assertThat(found.rootId()).isEqualTo(payment.id);
        assertThat(found.paymentReference()).isEqualTo(payment.reference());
        assertThat(found.amount()).isEqualByComparingTo("200.00");
        assertThat(found.expected()).contains(payment.snapshot().ledgerTransactionId().toString());
    }

    /** A posting under the right reference is not the one that the payment recorded. */
    @Test
    void anotherTransactionDoesNotReplaceTheRecordedOne() {
        LedgerSnapshot other = posting("200.00", "USD");

        assertThat(only(compare(payment, other))).satisfies(found -> {
            assertThat(found.type()).isEqualTo(DiscrepancyType.MISSING_LEDGER_POSTING);
            assertThat(found.observed()).contains(other.id().toString());
        });
    }

    @ParameterizedTest
    @EnumSource(value = PaymentStatus.class, names = {"REJECTED", "FAILED"})
    void unsuccessfulPaymentMayNotHaveAPosting(PaymentStatus status) {
        TestPayment refused = TestPayment.of("200.00", status, NOW);

        assertThat(compare(refused).outcome()).isEqualTo(Outcome.EXPECTED);
        assertThat(types(compare(refused, refused.transfer())))
                .containsExactly(DiscrepancyType.UNEXPECTED_LEDGER_POSTING);
    }

    @Test
    void heldPaymentMayNotHaveAPosting() {
        TestPayment held = TestPayment.of("6000.00", PaymentStatus.FRAUD_REVIEW, NOW);

        assertThat(compare(held).outcome()).isEqualTo(Outcome.EXPECTED);
        assertThat(types(compare(held, held.transfer())))
                .containsExactly(DiscrepancyType.HELD_PAYMENT_WITH_POSTING);
    }

    @ParameterizedTest
    @EnumSource(value = PaymentStatus.class,
            names = {"INITIATED", "VALIDATING", "PROCESSING", "RETRY_SCHEDULED", "PENDING_CONFIRMATION",
                    "MANUAL_REVIEW"})
    void unfinishedPaymentIsUndecidedUntilThereIsAPosting(PaymentStatus status) {
        TestPayment open = TestPayment.of("200.00", status, NOW);

        assertThat(compare(open)).isEqualTo(new Comparison(Outcome.PENDING, List.of()));
        assertThat(types(compare(open, open.transfer())))
                .containsExactly(DiscrepancyType.PENDING_PAYMENT_WITH_POSTING);
    }

    /** Otherwise every retry would make the difference look new again. */
    @Test
    void ageOfAPendingPaymentWithPostingIsTheAgeOfThePosting() {
        TestPayment open = TestPayment.of("200.00", PaymentStatus.PENDING_CONFIRMATION, NOW);
        LedgerSnapshot posting = open.transfer();
        open.change(PaymentStatus.PENDING_CONFIRMATION, NOW.plusSeconds(3600));

        assertThat(only(compare(open, posting)).since()).isEqualTo(NOW);
    }

    @Test
    void amountMustMatchExactly() {
        assertThat(only(compare(payment, recorded("199.99", "USD", payment.source, payment.destination))))
                .extracting(Discrepancy::type, Discrepancy::expected, Discrepancy::observed, Discrepancy::amount)
                .containsExactly(DiscrepancyType.AMOUNT_MISMATCH, "200.00", "199.99", new BigDecimal("0.01"));
    }

    @Test
    void scaleOfAnAmountIsNoDifference() {
        assertThat(compare(payment, recorded("200", "USD", payment.source, payment.destination)).outcome())
                .isEqualTo(Outcome.MATCHED);
    }

    @Test
    void currencyMustMatch() {
        assertThat(only(compare(payment, recorded("200.00", "EUR", payment.source, payment.destination))))
                .extracting(Discrepancy::type, Discrepancy::expected, Discrepancy::observed)
                .containsExactly(DiscrepancyType.CURRENCY_MISMATCH, "USD", "EUR");
    }

    @Test
    void sourceAccountMustMatch() {
        UUID other = UUID.randomUUID();

        assertThat(only(compare(payment, recorded("200.00", "USD", other, payment.destination))))
                .satisfies(found -> {
                    assertThat(found.type()).isEqualTo(DiscrepancyType.ACCOUNT_MISMATCH);
                    assertThat(found.expected()).contains("from " + payment.source);
                    assertThat(found.observed()).contains("from " + other);
                });
    }

    @Test
    void destinationAccountMustMatch() {
        UUID other = UUID.randomUUID();

        assertThat(only(compare(payment, recorded("200.00", "USD", payment.source, other))))
                .satisfies(found -> {
                    assertThat(found.type()).isEqualTo(DiscrepancyType.ACCOUNT_MISMATCH);
                    assertThat(found.expected()).contains("to " + payment.destination);
                    assertThat(found.observed()).contains("to " + other);
                });
    }

    @Test
    void severalDifferencesAreAllReported() {
        assertThat(types(compare(payment, recorded("1.00", "EUR", payment.destination, payment.source))))
                .containsExactlyInAnyOrder(DiscrepancyType.AMOUNT_MISMATCH, DiscrepancyType.CURRENCY_MISMATCH,
                        DiscrepancyType.ACCOUNT_MISMATCH);
    }

    @Test
    void secondPostingWithTheSameReferenceIsADuplicate() {
        LedgerSnapshot second = posting("200.00", "USD");

        assertThat(only(compare(payment, payment.transfer(), second)))
                .extracting(Discrepancy::type, Discrepancy::itemId, Discrepancy::ledgerTransactionId)
                .containsExactly(DiscrepancyType.DUPLICATE_LEDGER_POSTING, second.id(), second.id());
    }

    @Test
    void completedRefundWithoutReversalIsMissingIt() {
        RefundSnapshot refund = payment.refund(RefundStatus.COMPLETED);

        assertThat(only(compare(payment, payment.transfer())))
                .extracting(Discrepancy::type, Discrepancy::itemId, Discrepancy::refundId)
                .containsExactly(DiscrepancyType.MISSING_REVERSAL, refund.id(), refund.id());
    }

    @Test
    void refundedPaymentWithoutAnyRefundIsMissingItsReversal() {
        payment.change(PaymentStatus.REFUNDED, NOW);

        assertThat(types(compare(payment, payment.transfer()))).containsExactly(DiscrepancyType.MISSING_REVERSAL);
    }

    @Test
    void reversalWithoutRefundIsUnexpected() {
        LedgerSnapshot reversal = TestPayment.reversal(payment.transfer());

        assertThat(only(compare(payment, payment.transfer(), reversal)))
                .extracting(Discrepancy::type, Discrepancy::itemId, Discrepancy::reversedExactly)
                .containsExactly(DiscrepancyType.UNEXPECTED_REVERSAL, reversal.id(), false);
    }

    @ParameterizedTest
    @EnumSource(value = RefundStatus.class, names = {"REJECTED", "FAILED"})
    void unsuccessfulRefundMayNotHaveAReversal(RefundStatus status) {
        RefundSnapshot refund = payment.refund(status);

        assertThat(compare(payment, payment.transfer()).outcome()).isEqualTo(Outcome.MATCHED);
        assertThat(types(compare(payment, payment.transfer(), payment.reversal(refund))))
                .containsExactly(DiscrepancyType.UNEXPECTED_REVERSAL);
    }

    @ParameterizedTest
    @EnumSource(value = RefundStatus.class, names = {"INITIATED", "PROCESSING", "RETRY_SCHEDULED",
            "PENDING_CONFIRMATION", "MANUAL_REVIEW"})
    void unfinishedRefundIsUndecidedUntilThereIsAReversal(RefundStatus status) {
        RefundSnapshot refund = payment.refund(status);

        assertThat(compare(payment, payment.transfer()).outcome()).isEqualTo(Outcome.PENDING);
        assertThat(types(compare(payment, payment.transfer(), payment.reversal(refund))))
                .containsExactly(DiscrepancyType.PENDING_PAYMENT_WITH_POSTING);
    }

    /** The transfer itself is certain while only the refund is under review. */
    @Test
    void reviewOfARefundDoesNotQuestionTheTransfer() {
        payment.refund(RefundStatus.MANUAL_REVIEW);
        payment.change(PaymentStatus.MANUAL_REVIEW, NOW);

        assertThat(compare(payment, payment.transfer()).outcome()).isEqualTo(Outcome.PENDING);
        assertThat(types(compare(payment))).containsExactly(DiscrepancyType.MISSING_LEDGER_POSTING);
    }

    @Test
    void reversalMustReturnTheWholeAmount() {
        RefundSnapshot refund = payment.refund(RefundStatus.COMPLETED);
        LedgerSnapshot partial = TestPayment.reversal(payment.transfer(), refund.ledgerReversalId(),
                refund.ledgerReferenceId(), "150.00");

        assertThat(only(compare(payment, payment.transfer(), partial))).satisfies(found -> {
            assertThat(found.type()).isEqualTo(DiscrepancyType.REVERSAL_MISMATCH);
            assertThat(found.expected()).contains("200.00 USD");
            assertThat(found.observed()).contains("150.00 USD");
        });
    }

    @Test
    void reversalMustBelongToTheTransferOfThePayment() {
        RefundSnapshot refund = payment.refund(RefundStatus.COMPLETED);
        LedgerSnapshot foreign = TestPayment.reversal(TestPayment.unknownTransfer("200.00", NOW),
                refund.ledgerReversalId(), refund.ledgerReferenceId(), "200.00");

        assertThat(types(compare(payment, payment.transfer(), foreign)))
                .containsExactly(DiscrepancyType.REVERSAL_MISMATCH);
    }

    @Test
    void secondReversalIsUnexpected() {
        RefundSnapshot refund = payment.refund(RefundStatus.COMPLETED);
        LedgerSnapshot second = TestPayment.reversal(payment.transfer());

        assertThat(only(compare(payment, payment.transfer(), payment.reversal(refund), second)))
                .extracting(Discrepancy::type, Discrepancy::itemId)
                .containsExactly(DiscrepancyType.UNEXPECTED_REVERSAL, second.id());
    }

    @Test
    void differencesOfOnePaymentShareItsMoney() {
        payment.refund(RefundStatus.COMPLETED);

        assertThat(compare(payment).discrepancies()).extracting(Discrepancy::type, Discrepancy::rootId)
                .containsExactlyInAnyOrder(tuple(DiscrepancyType.MISSING_LEDGER_POSTING, payment.id),
                        tuple(DiscrepancyType.MISSING_REVERSAL, payment.id));
    }

    private static Comparison compare(TestPayment payment, LedgerSnapshot... postings) {
        return PaymentRules.compare(payment.snapshot(), List.of(postings));
    }

    private static List<DiscrepancyType> types(Comparison comparison) {
        assertThat(comparison.outcome()).isEqualTo(Outcome.DISCREPANCY);
        return comparison.discrepancies().stream().map(Discrepancy::type).toList();
    }

    private static Discrepancy only(Comparison comparison) {
        assertThat(comparison.outcome()).isEqualTo(Outcome.DISCREPANCY);
        assertThat(comparison.discrepancies()).hasSize(1);
        return comparison.discrepancies().getFirst();
    }

    /** The transaction that the payment recorded, with other contents. */
    private LedgerSnapshot recorded(String amount, String currency, UUID from, UUID to) {
        return payment.posting(payment.snapshot().ledgerTransactionId(), currency, amount, from, to);
    }

    private LedgerSnapshot posting(String amount, String currency) {
        return payment.posting(UUID.randomUUID(), currency, amount, payment.source, payment.destination);
    }
}
