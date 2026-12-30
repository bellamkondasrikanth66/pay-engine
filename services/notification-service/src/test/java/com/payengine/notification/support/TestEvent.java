package com.payengine.notification.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** A published example event with new IDs, so tests use exactly what the payment service promises. */
public final class TestEvent {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ObjectNode json;

    private TestEvent(ObjectNode json) {
        this.json = json;
    }

    /** An event about a new payment between two new accounts. */
    public static TestEvent of(String type) {
        try {
            Path example = Path.of("../../contracts/examples", type.toLowerCase().replace('_', '-') + ".json");
            TestEvent event = new TestEvent((ObjectNode) JSON.readTree(Files.readString(example)));
            event.set("eventId", UUID.randomUUID()).payment(UUID.randomUUID());
            event.payload().put("sourceAccountId", UUID.randomUUID().toString());
            event.payload().put("destinationAccountId", UUID.randomUUID().toString());
            return event;
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    /** The next event of the same payment. */
    public TestEvent then(String type) {
        TestEvent next = of(type).payment(paymentId());
        next.payload().put("sourceAccountId", payer().toString());
        next.payload().put("destinationAccountId", recipient().toString());
        next.json.put("aggregateSequence", json.get("aggregateSequence").asInt() + 1);
        return next;
    }

    private TestEvent payment(UUID id) {
        payload().put("paymentId", id.toString());
        return set("aggregateId", id);
    }

    public TestEvent set(String field, Object value) {
        json.set(field, JSON.valueToTree(value));
        return this;
    }

    public TestEvent setPayload(String field, Object value) {
        payload().set(field, JSON.valueToTree(value));
        return this;
    }

    public TestEvent without(String field) {
        json.remove(field);
        return this;
    }

    public TestEvent withoutPayload(String field) {
        payload().remove(field);
        return this;
    }

    public UUID id() {
        return UUID.fromString(json.get("eventId").asString());
    }

    public UUID paymentId() {
        return UUID.fromString(json.get("aggregateId").asString());
    }

    public UUID payer() {
        return UUID.fromString(payload().get("sourceAccountId").asString());
    }

    public UUID recipient() {
        return UUID.fromString(payload().get("destinationAccountId").asString());
    }

    public Instant occurredAt() {
        return Instant.parse(json.get("occurredAt").asString());
    }

    public byte[] bytes() {
        return json.toString().getBytes(StandardCharsets.UTF_8);
    }

    private ObjectNode payload() {
        return (ObjectNode) json.get("payload");
    }
}
