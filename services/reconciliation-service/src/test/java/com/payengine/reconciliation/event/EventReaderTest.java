package com.payengine.reconciliation.event;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;

import com.payengine.reconciliation.projection.LedgerSnapshot;
import com.payengine.reconciliation.projection.PaymentSnapshot;
import com.payengine.reconciliation.projection.PaymentStatus;
import com.payengine.reconciliation.projection.RefundSnapshot;
import com.payengine.reconciliation.projection.RefundStatus;
import com.payengine.reconciliation.projection.TransactionType;
import com.payengine.reconciliation.support.TestEvent;
import com.payengine.workspace.WorkspaceContext;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class EventReaderTest {

    private final EventReader reader =
            new EventReader(Validation.buildDefaultValidatorFactory().getValidator());

    @ParameterizedTest
    @EnumSource(PaymentEventType.class)
    void readsEveryPaymentEventOfTheContract(PaymentEventType type) {
        TestEvent event = TestEvent.of(type.name());

        PaymentSnapshot payment = reader.readPaymentEvent(event.bytes()).content();

        assertThat(payment.id()).isEqualTo(event.aggregateId());
        assertThat(payment.status()).isEqualTo(type.paymentStatus());
        assertThat(payment.updatedAt()).isEqualTo(event.occurredAt());
        assertThat(payment.refunds()).hasSize(type.refundStatus() == null ? 0 : 1);
    }

    @Test
    void readsTheTransferOfACompletedPayment() {
        TestEvent event = TestEvent.of("PAYMENT_COMPLETED");

        PaymentSnapshot payment = reader.readPaymentEvent(event.bytes()).content();

        assertThat(payment.ledgerReferenceId()).isEqualTo(event.uuid("ledgerReferenceId"));
        assertThat(payment.ledgerTransactionId()).isEqualTo(event.uuid("ledgerTransactionId"));
        assertThat(payment.eventSequence()).isEqualTo(2);
        assertThat(payment.createdAt()).isNull();
    }

    /** The ledger references of a refund event belong to the refund and not to the payment. */
    @Test
    void readsTheReversalOfACompletedRefund() {
        TestEvent event = TestEvent.of("REFUND_COMPLETED");

        PaymentSnapshot payment = reader.readPaymentEvent(event.bytes()).content();

        assertThat(payment.ledgerReferenceId()).isNull();
        assertThat(payment.ledgerTransactionId()).isNull();
        RefundSnapshot refund = payment.refunds().getFirst();
        assertThat(refund.status()).isEqualTo(RefundStatus.COMPLETED);
        assertThat(refund.ledgerReferenceId()).isEqualTo(event.uuid("ledgerReferenceId"));
        assertThat(refund.ledgerReversalId()).isEqualTo(event.uuid("ledgerTransactionId"));
    }

    @Test
    void acceptsEventsFromBeforeTheLedgerReferenceWasAdded() {
        TestEvent event = TestEvent.of("PAYMENT_COMPLETED").withoutPayload("ledgerReferenceId");

        assertThat(reader.readPaymentEvent(event.bytes()).content().ledgerReferenceId()).isNull();
    }

    @Test
    void readsTransfers() {
        TestEvent event = TestEvent.posting("TRANSFER_POSTED");

        LedgerSnapshot transaction = reader.readLedgerEvent(event.bytes()).content();

        assertThat(transaction.id()).isEqualTo(event.uuid("transactionId"));
        assertThat(transaction.referenceId()).isEqualTo(event.uuid("referenceId"));
        assertThat(transaction.type()).isEqualTo(TransactionType.TRANSFER);
        assertThat(transaction.amount()).isEqualTo(new BigDecimal("200.00"));
        assertThat(transaction.debitedAccountId()).isNotNull().isNotEqualTo(transaction.creditedAccountId());
        assertThat(transaction.creditedAccountId()).isNotNull();
        assertThat(transaction.reversalOf()).isNull();
    }

    @Test
    void readsDepositsWithoutASourceAccount() {
        LedgerSnapshot deposit = reader.readLedgerEvent(TestEvent.posting("DEPOSIT_POSTED").bytes()).content();

        assertThat(deposit.type()).isEqualTo(TransactionType.DEPOSIT);
        assertThat(deposit.debitedAccountId()).isNull();
        assertThat(deposit.creditedAccountId()).isNotNull();
    }

    @Test
    void readsReversalsWithTheirOriginal() {
        TestEvent event = TestEvent.posting("REVERSAL_POSTED");

        LedgerSnapshot reversal = reader.readLedgerEvent(event.bytes()).content();

        assertThat(reversal.type()).isEqualTo(TransactionType.REVERSAL);
        assertThat(reversal.id()).isEqualTo(event.uuid("transactionId"));
        assertThat(reversal.reversalOf()).isEqualTo(event.aggregateId());
    }

    @Test
    void ignoresUnknownEventTypesAndFields() {
        TestEvent unknown = TestEvent.of("PAYMENT_COMPLETED").set("eventType", "PAYMENT_ARCHIVED");
        TestEvent extended = TestEvent.of("PAYMENT_COMPLETED").set("tenant", "x").setPayload("note", "y");

        assertThat(reader.readPaymentEvent(unknown.bytes()).content()).isNull();
        assertThat(reader.readLedgerEvent(unknown.bytes()).content()).isNull();
        assertThat(reader.readPaymentEvent(extended.bytes()).content().status()).isEqualTo(PaymentStatus.COMPLETED);
    }

    static Stream<Arguments> invalidPaymentEvents() {
        return Stream.of(
                arguments("eventId", change(event -> event.without("eventId"))),
                arguments("occurredAt", change(event -> event.set("occurredAt", "yesterday"))),
                arguments("aggregateSequence", change(event -> event.set("aggregateSequence", 0))),
                arguments("correlationId", change(event -> event.set("correlationId", "a b"))),
                arguments("payload", change(event -> event.set("payload", "text"))),
                arguments("paymentId", change(event -> event.setPayload("paymentId", UUID.randomUUID()))),
                arguments("amount", change(event -> event.setPayload("amount", "1e3"))),
                arguments("currency", change(event -> event.setPayload("currency", "usd"))),
                arguments("sourceAccountId", change(event -> event.withoutPayload("sourceAccountId"))));
    }

    private static Consumer<TestEvent> change(Consumer<TestEvent> change) {
        return change;
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidPaymentEvents")
    void refusesInvalidPaymentEvents(String field, Consumer<TestEvent> change) {
        TestEvent event = TestEvent.of("PAYMENT_COMPLETED");
        change.accept(event);

        assertThatExceptionOfType(InvalidEventException.class)
                .isThrownBy(() -> reader.readPaymentEvent(event.bytes()))
                .withMessageContaining(field)
                .extracting(InvalidEventException::reason).isEqualTo(FailureReason.INVALID_EVENT);
    }

    @Test
    void refusesARefundEventWithoutItsRefund() {
        assertInvalid(() -> reader.readPaymentEvent(
                TestEvent.of("REFUND_COMPLETED").withoutPayload("refundId").bytes()), "refundId");
    }

    @Test
    void refusesAReversalWithoutItsOriginal() {
        assertInvalid(() -> reader.readLedgerEvent(
                TestEvent.posting("REVERSAL_POSTED").withoutPayload("reversalOf").bytes()), "reversalOf");
    }

    @Test
    void refusesATransactionWithoutEntries() {
        assertInvalid(() -> reader.readLedgerEvent(
                TestEvent.posting("TRANSFER_POSTED").withoutPayload("entries").bytes()), "entries");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "null", "[]", "{\"eventId\":", "\"text\""})
    void refusesAnythingButAJsonObject(String value) {
        assertThatExceptionOfType(InvalidEventException.class)
                .isThrownBy(() -> reader.readLedgerEvent(value.getBytes(StandardCharsets.UTF_8)))
                .extracting(InvalidEventException::reason).isEqualTo(FailureReason.MALFORMED_JSON);
    }

    @Test
    void refusesOtherSchemaVersionsBeforeReadingAnythingElse() {
        assertThatExceptionOfType(InvalidEventException.class)
                .isThrownBy(() -> reader.readLedgerEvent("{\"schemaVersion\": 3}".getBytes(StandardCharsets.UTF_8)))
                .extracting(InvalidEventException::reason).isEqualTo(FailureReason.UNSUPPORTED_SCHEMA_VERSION);
    }

    @Test
    void onlyEventsFromBeforeWorkspacesMayLeaveTheirsOut() {
        TestEvent event = TestEvent.of("PAYMENT_COMPLETED").without("workspaceId");

        assertInvalid(() -> reader.readPaymentEvent(event.bytes()), "workspaceId");
        assertThat(reader.readPaymentEvent(event.set("schemaVersion", 1).bytes()).envelope().workspaceId())
                .isEqualTo(WorkspaceContext.DEVELOPMENT);
    }

    private static void assertInvalid(Runnable read, String field) {
        assertThatExceptionOfType(InvalidEventException.class).isThrownBy(read::run).withMessageContaining(field);
    }
}
