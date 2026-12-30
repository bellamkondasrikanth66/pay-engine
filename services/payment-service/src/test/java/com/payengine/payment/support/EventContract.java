package com.payengine.payment.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;

import com.networknt.schema.ExecutionContext;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** Compares events with the published contract, which other services rely on. */
public final class EventContract {

    private static final Path CONTRACTS = Path.of("../../contracts");

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final Schema SCHEMA = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
            .getSchema(read("events/payment-event.v1.schema.json"), InputFormat.JSON);

    private EventContract() {
    }

    /**
     * Checks the schema, and that the event has exactly the fields of the published example.
     * A renamed, removed or undocumented field therefore fails.
     */
    public static void assertFollowsContract(String event) {
        assertThat(SCHEMA.validate(event, InputFormat.JSON,
                (Consumer<ExecutionContext>) context -> context.executionConfig(
                        config -> config.formatAssertionsEnabled(true)))).isEmpty();
        JsonNode actual = JSON.readTree(event);
        String example = actual.get("eventType").asString().toLowerCase().replace('_', '-') + ".json";
        assertThat(fields("", actual)).as(example).isEqualTo(fields("", JSON.readTree(read("examples/" + example))));
    }

    private static Set<String> fields(String path, JsonNode node) {
        Set<String> fields = new TreeSet<>();
        node.properties().forEach(field -> {
            fields.add(path + field.getKey());
            fields.addAll(fields(path + field.getKey() + ".", field.getValue()));
        });
        for (int i = 0; node.isArray() && i < node.size(); i++) {
            fields.addAll(fields(path + i + ".", node.get(i)));
        }
        return fields;
    }

    private static String read(String file) {
        try {
            return Files.readString(CONTRACTS.resolve(file));
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
