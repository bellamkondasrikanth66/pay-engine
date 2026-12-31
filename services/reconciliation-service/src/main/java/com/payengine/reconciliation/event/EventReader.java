package com.payengine.reconciliation.event;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.payengine.reconciliation.projection.LedgerSnapshot;
import com.payengine.reconciliation.projection.PaymentSnapshot;
import com.payengine.reconciliation.projection.RefundSnapshot;
import com.payengine.reconciliation.projection.TransactionType;
import com.payengine.workspace.WorkspaceContext;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DatabindException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import org.springframework.stereotype.Component;

/** Turns the bytes of a Kafka record into an event, or explains why that is impossible. */
@Component
class EventReader {

    /** From before there were workspaces. Such events can only be about the development workspace. */
    private static final int WITHOUT_WORKSPACE = 1;

    private static final int CURRENT_VERSION = 2;

    private static final String AMOUNT = "[0-9]{1,17}\\.[0-9]{2}";

    private static final Map<String, TransactionType> POSTINGS = Map.of(
            "DEPOSIT_POSTED", TransactionType.DEPOSIT,
            "TRANSFER_POSTED", TransactionType.TRANSFER,
            "REVERSAL_POSTED", TransactionType.REVERSAL);

    // Independent of the web API's settings. New fields must not break this consumer.
    private final JsonMapper json = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    private final Validator validator;

    EventReader(Validator validator) {
        this.validator = validator;
    }

    /** @param content null if this service does not know the event type */
    record Event<T>(EventEnvelope envelope, T content) {
    }

    /** Events from before the ledger reference was added are accepted without it. */
    Event<PaymentSnapshot> readPaymentEvent(byte[] value) {
        EventEnvelope envelope = readEnvelope(value);
        PaymentEventType type = PaymentEventType.named(envelope.eventType()).orElse(null);
        if (type == null) {
            return new Event<>(envelope, null);
        }
        PaymentPayload payload = convert(envelope.payload(), PaymentPayload.class);
        if (!payload.paymentId().equals(envelope.aggregateId())) {
            throw new InvalidEventException(FailureReason.INVALID_EVENT, "paymentId must be the aggregate");
        }
        boolean refund = type.refundStatus() != null;
        if (refund && (payload.refundId() == null || payload.refundReference() == null)) {
            throw new InvalidEventException(FailureReason.INVALID_EVENT, "refundId and refundReference are required");
        }
        BigDecimal amount = new BigDecimal(payload.amount());
        return new Event<>(envelope, new PaymentSnapshot(
                payload.paymentId(), payload.paymentReference(), payload.sourceAccountId(),
                payload.destinationAccountId(), amount, payload.currency(), type.paymentStatus(),
                refund ? null : payload.ledgerReferenceId(),
                refund ? null : payload.ledgerTransactionId(),
                envelope.aggregateSequence(),
                type == PaymentEventType.PAYMENT_INITIATED ? envelope.occurredAt() : null,
                envelope.occurredAt(),
                refund ? List.of(new RefundSnapshot(payload.refundId(), payload.refundReference(),
                        type.refundStatus(), amount, payload.currency(), payload.ledgerReferenceId(), null,
                        payload.ledgerTransactionId())) : List.of()));
    }

    Event<LedgerSnapshot> readLedgerEvent(byte[] value) {
        EventEnvelope envelope = readEnvelope(value);
        TransactionType type = POSTINGS.get(envelope.eventType());
        if (type == null) {
            return new Event<>(envelope, null);
        }
        LedgerPayload payload = convert(envelope.payload(), LedgerPayload.class);
        if ((type == TransactionType.REVERSAL) != (payload.reversalOf() != null)) {
            throw new InvalidEventException(FailureReason.INVALID_EVENT, "reversalOf does not fit the event type");
        }
        return new Event<>(envelope, new LedgerSnapshot(payload.transactionId(), payload.referenceId(), type,
                new BigDecimal(payload.amount()), payload.currency(), payload.reversalOf(),
                payload.onlyAccount("DEBIT"), payload.onlyAccount("CREDIT"), envelope.occurredAt()));
    }

    /** The event's ID as far as it can be found, for describing an event that failed. */
    Optional<String> findEventId(byte[] value) {
        try {
            return Optional.of(parse(value).path("eventId"))
                    .filter(JsonNode::isString)
                    .map(JsonNode::asString)
                    .filter(id -> id.length() <= 100);
        }
        catch (InvalidEventException ex) {
            return Optional.empty();
        }
    }

    private EventEnvelope readEnvelope(byte[] value) {
        ObjectNode event = parse(value);
        JsonNode version = event.path("schemaVersion");
        if (!version.isIntegralNumber()) {
            throw new InvalidEventException(FailureReason.INVALID_EVENT, "schemaVersion must be a whole number");
        }
        // Checked first, because nothing is known about the other fields of a newer version.
        if (!version.canConvertToInt() || version.asInt() != WITHOUT_WORKSPACE && version.asInt() != CURRENT_VERSION) {
            throw new InvalidEventException(FailureReason.UNSUPPORTED_SCHEMA_VERSION,
                    "The event does not have schema version " + WITHOUT_WORKSPACE + " or " + CURRENT_VERSION);
        }
        if (version.asInt() == WITHOUT_WORKSPACE) {
            event.put("workspaceId", WorkspaceContext.DEVELOPMENT.toString());
        }
        return convert(event, EventEnvelope.class);
    }

    private ObjectNode parse(byte[] value) {
        JsonNode event;
        try {
            event = json.readTree(value == null ? new byte[0] : value);
        }
        catch (JacksonException ex) {
            throw new InvalidEventException(FailureReason.MALFORMED_JSON, "The event is not valid JSON");
        }
        if (!(event instanceof ObjectNode object)) {
            throw new InvalidEventException(FailureReason.MALFORMED_JSON, "The event is not a JSON object");
        }
        return object;
    }

    private <T> T convert(JsonNode node, Class<T> type) {
        T converted;
        try {
            converted = node.isObject() ? json.treeToValue(node, type) : null;
        }
        catch (DatabindException ex) {
            throw new InvalidEventException(FailureReason.INVALID_EVENT, "Invalid value for "
                    + ex.getPath().stream().map(JacksonException.Reference::getPropertyName)
                            .collect(Collectors.joining(".")));
        }
        if (converted == null) {
            throw new InvalidEventException(FailureReason.INVALID_EVENT, "payload must be an object");
        }
        Set<ConstraintViolation<T>> violations = validator.validate(converted);
        if (!violations.isEmpty()) {
            throw new InvalidEventException(FailureReason.INVALID_EVENT, violations.stream()
                    .map(violation -> violation.getPropertyPath() + " " + violation.getMessage())
                    .sorted()
                    .collect(Collectors.joining(", ")));
        }
        return converted;
    }

    private record PaymentPayload(
            @NotNull UUID paymentId,
            @NotBlank @Size(max = 100) String paymentReference,
            UUID refundId,
            @Size(max = 100) String refundReference,
            @NotNull UUID sourceAccountId,
            @NotNull UUID destinationAccountId,
            @NotNull @Pattern(regexp = AMOUNT) String amount,
            @NotNull @Pattern(regexp = "[A-Z]{3}") String currency,
            UUID ledgerReferenceId,
            UUID ledgerTransactionId) {
    }

    private record LedgerPayload(
            @NotNull UUID transactionId,
            @NotNull UUID referenceId,
            @NotNull @Pattern(regexp = AMOUNT) String amount,
            @NotNull @Pattern(regexp = "[A-Z]{3}") String currency,
            UUID reversalOf,
            @NotEmpty List<@Valid Entry> entries) {

        private record Entry(UUID accountId, @NotNull String entryType) {
        }

        /** Null for a system account, or if there is not exactly one such entry. */
        UUID onlyAccount(String entryType) {
            List<Entry> matching = entries.stream().filter(entry -> entryType.equals(entry.entryType())).toList();
            return matching.size() == 1 ? matching.getFirst().accountId() : null;
        }
    }
}
