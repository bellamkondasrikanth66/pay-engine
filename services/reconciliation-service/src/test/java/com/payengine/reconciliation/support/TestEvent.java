package com.payengine.reconciliation.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** A published example event with new IDs, so tests use exactly what the other services promise. */
public final class TestEvent {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ObjectNode json;

    private TestEvent(ObjectNode json) {
        this.json = json;
    }

    /** An event about a new payment between two new accounts. */
    public static TestEvent of(String type) {
        TestEvent event = example(type).payment(UUID.randomUUID());
        event.payload().put("sourceAccountId", UUID.randomUUID().toString());
        event.payload().put("destinationAccountId", UUID.randomUUID().toString());
        return event.setIfPresent("ledgerReferenceId").setIfPresent("ledgerTransactionId");
    }

    /** An event about a new ledger transaction with new accounts. */
    public static TestEvent posting(String type) {
        TestEvent event = example(type).setPayload("transactionId", UUID.randomUUID())
                .setPayload("referenceId", UUID.randomUUID()).setIfPresent("reversalOf");
        event.payload().get("entries").forEach(entry -> {
            if (entry.has("accountId")) {
                ((ObjectNode) entry).put("accountId", UUID.randomUUID().toString());
            }
        });
        // A reversal belongs to the transaction that it reverses.
        return event.set("aggregateId", event.uuid(
                event.payload().has("reversalOf") ? "reversalOf" : "transactionId"));
    }

    private static TestEvent example(String type) {
        try {
            Path example = Path.of("../../contracts/examples", type.toLowerCase().replace('_', '-') + ".json");
            return new TestEvent((ObjectNode) JSON.readTree(Files.readString(example)))
                    .set("eventId", UUID.randomUUID());
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    /** The next event of the same payment. */
    public TestEvent then(String type) {
        TestEvent next = of(type).payment(aggregateId());
        next.payload().put("sourceAccountId", uuid("sourceAccountId").toString());
        next.payload().put("destinationAccountId", uuid("destinationAccountId").toString());
        if (next.payload().has("refundId") == payload().has("refundId")) {
            next.setPayload("ledgerReferenceId", uuid("ledgerReferenceId"));
        }
        next.json.put("aggregateSequence", json.get("aggregateSequence").asInt() + 1);
        return next;
    }

    private TestEvent payment(UUID id) {
        return setPayload("paymentId", id).set("aggregateId", id);
    }

    private TestEvent setIfPresent(String field) {
        return payload().has(field) ? setPayload(field, UUID.randomUUID()) : this;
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

    public UUID aggregateId() {
        return UUID.fromString(json.get("aggregateId").asString());
    }

    /** An ID from the payload. */
    public UUID uuid(String field) {
        return UUID.fromString(payload().get(field).asString());
    }

    public String topic() {
        return json.get("aggregateType").asString().equals("PAYMENT") ? EventStream.PAYMENTS : EventStream.LEDGER;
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
