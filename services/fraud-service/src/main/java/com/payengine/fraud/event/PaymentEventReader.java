package com.payengine.fraud.event;

import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import com.payengine.fraud.activity.PaymentOutcome;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DatabindException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.stereotype.Component;

/** Turns the bytes of a Kafka record into an event, or explains why that is impossible. */
@Component
class PaymentEventReader {

    private static final int SUPPORTED_VERSION = 1;

    // Independent of the web API's settings. New fields must not break this consumer.
    private final JsonMapper json = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    private final Validator validator;

    PaymentEventReader(Validator validator) {
        this.validator = validator;
    }

    PaymentEvent read(byte[] value) {
        JsonNode event = parse(value);
        JsonNode version = event.path("schemaVersion");
        if (!version.isIntegralNumber()) {
            throw new InvalidEventException(FailureReason.INVALID_EVENT, "schemaVersion must be a whole number");
        }
        // Checked first, because nothing is known about the other fields of a newer version.
        if (!version.canConvertToInt() || version.asInt() != SUPPORTED_VERSION) {
            throw new InvalidEventException(FailureReason.UNSUPPORTED_SCHEMA_VERSION,
                    "The event does not have schema version " + SUPPORTED_VERSION);
        }
        PaymentEvent.Envelope envelope = convert(event, PaymentEvent.Envelope.class);
        Optional<PaymentOutcome> outcome = PaymentOutcome.ofEvent(envelope.eventType());
        if (outcome.isEmpty()) {
            return new PaymentEvent(envelope, null, null);
        }
        PaymentEvent.Details details = convert(envelope.payload(), PaymentEvent.Details.class);
        if (outcome.get() != PaymentOutcome.COMPLETED && details.reasonCode() == null) {
            throw new InvalidEventException(FailureReason.INVALID_EVENT, "reasonCode must not be null");
        }
        return new PaymentEvent(envelope, outcome.get(), details);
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

    private JsonNode parse(byte[] value) {
        JsonNode event;
        try {
            event = json.readTree(value == null ? new byte[0] : value);
        }
        catch (JacksonException ex) {
            throw new InvalidEventException(FailureReason.MALFORMED_JSON, "The event is not valid JSON");
        }
        if (!event.isObject()) {
            throw new InvalidEventException(FailureReason.MALFORMED_JSON, "The event is not a JSON object");
        }
        return event;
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
}
