package com.payengine.fraud.event;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import com.payengine.fraud.activity.PaymentOutcome;
import com.payengine.fraud.support.TestEvent;
import com.payengine.workspace.WorkspaceContext;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

class PaymentEventReaderTest {

    private final PaymentEventReader reader = new PaymentEventReader(
            Validation.buildDefaultValidatorFactory().getValidator());

    /** The examples are checked against the schema and the payment service's real events. */
    @ParameterizedTest
    @EnumSource(PaymentOutcome.class)
    void readsThePublishedExampleOfEveryOutcome(PaymentOutcome outcome) {
        TestEvent example = TestEvent.of("PAYMENT_" + outcome);

        PaymentEvent event = reader.read(example.bytes());

        assertThat(event.outcome()).isEqualTo(outcome);
        assertThat(event.envelope().eventId()).isEqualTo(example.id());
        assertThat(event.envelope().occurredAt()).isEqualTo(example.occurredAt());
        assertThat(event.details().paymentId()).isEqualTo(example.paymentId());
        assertThat(event.details().amountAsDecimal()).isEqualByComparingTo("200.00");
        assertThat(event.details().reasonCode() == null).isEqualTo(outcome == PaymentOutcome.COMPLETED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PAYMENT_INITIATED", "PAYMENT_PENDING_CONFIRMATION", "PAYMENT_MANUAL_REVIEW",
            "REFUND_COMPLETED", "REFUND_REJECTED"})
    void eventsThatEndNoPaymentHaveNoOutcome(String type) {
        PaymentEvent event = reader.read(TestEvent.of(type).bytes());

        assertThat(event.outcome()).isNull();
        assertThat(event.envelope().eventType()).isEqualTo(type);
    }

    @Test
    void ignoresNewFields() {
        TestEvent event = TestEvent.of("PAYMENT_COMPLETED").set("region", "new").setPayload("fee", "0.10");

        assertThat(reader.read(event.bytes()).outcome()).isEqualTo(PaymentOutcome.COMPLETED);
    }

    @Test
    void acceptsNewEventTypesWithoutLookingAtTheirPayload() {
        TestEvent event = TestEvent.of("PAYMENT_COMPLETED").set("eventType", "PAYMENT_DISPUTED")
                .withoutPayload("amount");

        PaymentEvent read = reader.read(event.bytes());

        assertThat(read.outcome()).isNull();
        assertThat(read.envelope().eventType()).isEqualTo("PAYMENT_DISPUTED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{", "not json", "[]", "42", "null", "{\"eventId\": }", "{} trailing"})
    void rejectsWhatIsNotAJsonObject(String value) {
        assertInvalid(value.getBytes(StandardCharsets.UTF_8), FailureReason.MALFORMED_JSON);
    }

    @Test
    void rejectsRecordsWithoutValueAndInvalidBytes() {
        assertInvalid(null, FailureReason.MALFORMED_JSON);
        assertInvalid(new byte[] {(byte) 0xC3, (byte) 0x28, 0}, FailureReason.MALFORMED_JSON);
    }

    @Test
    void eventsFromBeforeWorkspacesBelongToDevelopment() {
        TestEvent event = TestEvent.of("PAYMENT_COMPLETED").set("schemaVersion", 1);

        assertThat(reader.read(event.without("workspaceId").bytes()).envelope().workspaceId())
                .isEqualTo(WorkspaceContext.DEVELOPMENT);
        assertThat(reader.read(event.set("workspaceId", UUID.randomUUID()).bytes()).envelope().workspaceId())
                .as("a field that version 1 does not have").isEqualTo(WorkspaceContext.DEVELOPMENT);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "3", "99999999999"})
    void rejectsOtherVersionsWhateverTheyContain(String version) {
        assertInvalid(("{\"schemaVersion\": " + version + "}").getBytes(StandardCharsets.UTF_8),
                FailureReason.UNSUPPORTED_SCHEMA_VERSION);
    }

    @ParameterizedTest
    @ValueSource(strings = {"eventId", "eventType", "schemaVersion", "workspaceId", "aggregateId",
            "aggregateSequence", "correlationId", "occurredAt", "payload"})
    void requiresFieldsOfTheEnvelope(String field) {
        assertInvalid(TestEvent.of("PAYMENT_COMPLETED").without(field).bytes(), FailureReason.INVALID_EVENT);
    }

    @ParameterizedTest
    @ValueSource(strings = {"paymentId", "sourceAccountId", "destinationAccountId", "amount", "currency",
            "reasonCode"})
    void requiresFieldsOfThePayload(String field) {
        assertInvalid(TestEvent.of("PAYMENT_REJECTED").withoutPayload(field).bytes(), FailureReason.INVALID_EVENT);
    }

    @ParameterizedTest
    @CsvSource({"eventId,no-uuid", "aggregateSequence,0", "aggregateSequence,first", "occurredAt,yesterday",
            "correlationId,a b", "payload,text", "schemaVersion,one", "workspaceId,ALL"})
    void rejectsInvalidValuesWithoutRepeatingThem(String field, String value) {
        InvalidEventException failure = assertInvalid(
                TestEvent.of("PAYMENT_COMPLETED").set(field, value).bytes(), FailureReason.INVALID_EVENT);

        assertThat(failure).hasMessageContaining(field).hasMessageNotContaining(value + "\"").hasNoCause();
    }

    @ParameterizedTest
    @ValueSource(strings = {"200", "-1.00", "1e3", "200.001", "$200.00"})
    void rejectsInvalidAmounts(String amount) {
        assertInvalid(TestEvent.of("PAYMENT_COMPLETED").setPayload("amount", amount).bytes(),
                FailureReason.INVALID_EVENT);
    }

    @Test
    void findsTheIdOfAnInvalidEvent() {
        TestEvent event = TestEvent.of("PAYMENT_COMPLETED").without("payload");

        assertThat(reader.findEventId(event.bytes())).contains(event.id().toString());
        assertThat(reader.findEventId(event.without("eventId").bytes())).isEmpty();
        assertThat(reader.findEventId(new byte[] {'{'})).isEmpty();
        assertThat(reader.findEventId(null)).isEmpty();
    }

    private InvalidEventException assertInvalid(byte[] value, FailureReason reason) {
        return assertThatExceptionOfType(InvalidEventException.class)
                .isThrownBy(() -> reader.read(value))
                .satisfies(failure -> assertThat(FailureReason.of(new RuntimeException(failure))).isEqualTo(reason))
                .actual();
    }
}
