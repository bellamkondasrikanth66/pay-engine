package com.payengine.ledger.event;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import com.jayway.jsonpath.JsonPath;
import com.payengine.ledger.support.Concurrently;
import com.payengine.ledger.support.EventContract;
import com.payengine.ledger.support.IntegrationTest;
import com.payengine.ledger.support.LedgerDatabase;
import com.payengine.ledger.support.LedgerTestClient;
import com.payengine.ledger.support.LedgerTestClient.Response;
import com.payengine.outbox.OutboxPublisher;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.kafka.KafkaContainer;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static com.payengine.ledger.support.LedgerTestClient.newKey;
import static com.payengine.ledger.support.LedgerTestClient.reversalBody;
import static com.payengine.ledger.support.LedgerTestClient.transferBody;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** The way of an event from a posting to a real Kafka broker. */
@IntegrationTest
class LedgerEventsIT {

    private static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.4.0")
            .withEnv("KAFKA_HEAP_OPTS", "-Xms256m -Xmx256m")
            .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false");

    @DynamicPropertySource
    static void connect(DynamicPropertyRegistry registry) {
        KAFKA.start();
        registry.add("KAFKA_BOOTSTRAP_SERVERS", KAFKA::getBootstrapServers);
        registry.add("payengine.outbox.max-delay", () -> "1s");
    }

    @Autowired
    private LedgerTestClient ledger;

    @Autowired
    private LedgerDatabase database;

    @Autowired
    private OutboxPublisher publisher;

    private UUID sender;

    private UUID recipient;

    @BeforeAll
    static void createTopic() throws Exception {
        KAFKA.start();
        try (Admin admin = Admin.create(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()))) {
            admin.createTopics(List.of(new NewTopic(LedgerEvents.TOPIC, 3, (short) 1))).all()
                    .get(30, TimeUnit.SECONDS);
        }
    }

    @BeforeEach
    void openAccounts() {
        sender = ledger.openAccount("100");
        recipient = ledger.openAccount("0");
    }

    @AfterEach
    void removeFailures() {
        database.asOwner().execute("DROP FUNCTION IF EXISTS inject_failure CASCADE");
        ledger.assertBalancesMatchJournal();
    }

    @Test
    void everyPostingIsPublishedOnceAccordingToTheContract() {
        String deposit = ledger.deposit(sender, "25").id();
        String transfer = ledger.transfer(sender, recipient, "10").id();
        String reversal = ledger.reverse(transfer).id();

        publishAll();

        List<String> depositEvents = published(deposit);
        List<String> transferEvents = published(transfer);
        assertThat(depositEvents).hasSize(1).allSatisfy(EventContract::assertFollowsContract);
        assertThat(transferEvents).hasSize(2).allSatisfy(EventContract::assertFollowsContract);
        assertThat(transferEvents.stream().map(event -> JsonPath.<String>read(event, "$.eventType")))
                .containsExactly("TRANSFER_POSTED", "REVERSAL_POSTED");
        assertThat(JsonPath.<String>read(transferEvents.getFirst(), "$.payload.amount")).isEqualTo("10.00");
        assertThat(JsonPath.<String>read(transferEvents.getLast(), "$.payload.transactionId")).isEqualTo(reversal);
        assertThat(JsonPath.<String>read(transferEvents.getLast(), "$.payload.reversalOf")).isEqualTo(transfer);
        assertThat(transferEvents).noneMatch(event -> event.contains("Rent"));
    }

    @Test
    void repeatedAndSimultaneousRequestsAddNoEvents() throws Exception {
        String key = newKey();
        String body = transferBody(sender, recipient, "10", UUID.randomUUID());
        List<Response> responses = Concurrently.run(10, i -> ledger.transfer(key, body));
        String transfer = responses.getFirst().id();
        String reversalKey = newKey();
        String reversalBody = reversalBody(UUID.randomUUID());
        ledger.reverse(reversalKey, transfer, reversalBody);
        ledger.reverse(reversalKey, transfer, reversalBody);

        assertThat(stored(transfer)).containsExactly("1 TRANSFER_POSTED", "2 REVERSAL_POSTED");
        assertThat(eventsAbout(sender)).isEqualTo(3);
    }

    @Test
    void refusedPostingHasNoEvent() {
        ledger.transfer(sender, recipient, "1000").assertProblem(422, "INSUFFICIENT_FUNDS");

        assertThat(eventsAbout(sender)).isEqualTo(1);
        assertThat(eventsAbout(recipient)).isZero();
    }

    @Test
    void nothingIsPostedWithoutItsEvent() {
        database.asOwner().execute("""
                CREATE FUNCTION inject_failure() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    RAISE EXCEPTION 'injected failure';
                END;
                $$
                """);
        database.asOwner().execute("CREATE TRIGGER inject_failure BEFORE INSERT ON outbox_events FOR EACH ROW "
                + "EXECUTE FUNCTION inject_failure()");
        String key = newKey();
        UUID reference = UUID.randomUUID();
        String body = transferBody(sender, recipient, "10", reference);

        ledger.transfer(key, body).assertProblem(500, "INTERNAL_ERROR");

        assertThat(database.countTransactions(reference)).isZero();
        assertThat(ledger.balance(sender)).isEqualTo("100.00");
        assertThat(ledger.balance(recipient)).isEqualTo("0.00");
        database.asOwner().execute("DROP FUNCTION inject_failure CASCADE");
        assertThat(ledger.transfer(key, body).status()).isEqualTo(201);
        assertThat(eventsAbout(recipient)).isEqualTo(1);
    }

    @Test
    void eventCarriesTheCorrelationIdOfItsRequest() {
        Response transfer = ledger.send(post("/internal/v1/ledger/transfers").header("Idempotency-Key", newKey())
                .header("X-Correlation-Id", "order-4711"), transferBody(sender, recipient, "10", UUID.randomUUID()));

        assertThat(database.asService().queryForObject("SELECT correlation_id FROM outbox_events "
                + "WHERE aggregate_id = ?", String.class, UUID.fromString(transfer.id()))).isEqualTo("order-4711");
    }

    @Test
    void postingSucceedsWhileKafkaIsUnavailable() {
        publishAll();
        String transfer;
        KAFKA.getDockerClient().pauseContainerCmd(KAFKA.getContainerId()).exec();
        try {
            transfer = ledger.transfer(sender, recipient, "10").id();
            assertThat(publisher.publishDueEvents()).isZero();
            assertThat(ledger.balance(recipient)).isEqualTo("10.00");
        }
        finally {
            KAFKA.getDockerClient().unpauseContainerCmd(KAFKA.getContainerId()).exec();
        }

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            publisher.publishDueEvents();
            assertThat(published(transfer).stream().map(event -> JsonPath.<String>read(event, "$.eventId")).distinct())
                    .hasSize(1);
        });
    }

    private void publishAll() {
        while (publisher.publishDueEvents() > 0) {
            // Each call publishes one batch.
        }
    }

    private List<String> stored(String aggregate) {
        return database.asService().queryForList("SELECT aggregate_sequence || ' ' || event_type FROM outbox_events "
                + "WHERE aggregate_id = ? ORDER BY aggregate_sequence", String.class, UUID.fromString(aggregate));
    }

    private int eventsAbout(UUID account) {
        return database.asService().queryForObject("SELECT count(*) FROM outbox_events WHERE payload::text LIKE ?",
                Integer.class, "%" + account + "%");
    }

    /** The events with this key in the order in which their partition holds them. */
    private static List<String> published(String key) {
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(
                Map.of("bootstrap.servers", KAFKA.getBootstrapServers()), new StringDeserializer(),
                new StringDeserializer())) {
            List<TopicPartition> partitions = IntStream.range(0, 3)
                    .mapToObj(i -> new TopicPartition(LedgerEvents.TOPIC, i)).toList();
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            Map<TopicPartition, Long> ends = consumer.endOffsets(partitions);
            List<ConsumerRecord<String, String>> records = new ArrayList<>();
            while (partitions.stream().anyMatch(partition -> consumer.position(partition) < ends.get(partition))) {
                consumer.poll(Duration.ofMillis(200)).forEach(records::add);
            }
            return records.stream().filter(record -> key.equals(record.key())).map(ConsumerRecord::value).toList();
        }
    }
}
