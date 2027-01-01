package com.payengine.outbox;

import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

import com.jayway.jsonpath.JsonPath;
import com.payengine.observability.EventTraces;
import com.payengine.observability.SampledGauges;
import com.payengine.observability.Spans;
import com.payengine.workspace.WorkspaceContext;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.postgresql.PGConnection;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = WebEnvironment.NONE, properties = {"spring.application.name=test-service",
        "payengine.outbox.enabled=false", "payengine.outbox.max-attempts=3"})
class OutboxIT {

    private final String topic = "test." + UUID.randomUUID();

    @Autowired
    private Outbox outbox;

    @Autowired
    private OutboxStore store;

    @Autowired
    private OutboxPublisher publisher;

    @Autowired
    private OutboxProperties properties;

    @Autowired
    private JdbcTemplate database;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private KafkaContainer kafka;

    @Autowired
    private MutableClock clock;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private SampledGauges gauges;

    @Autowired
    private JdbcConnectionDetails connection;

    private TransactionTemplate transaction;

    private WorkspaceContext.Scope workspace;

    @BeforeEach
    void createTopic() throws Exception {
        workspace = WorkspaceContext.use(WorkspaceContext.DEVELOPMENT);
        transaction = new TransactionTemplate(transactionManager);
        database.execute("DELETE FROM outbox_events");
        try (Admin admin = Admin.create(Map.of("bootstrap.servers", kafka.getBootstrapServers()))) {
            admin.createTopics(List.of(new NewTopic(topic, 3, (short) 1))).all().get(30, TimeUnit.SECONDS);
        }
    }

    @AfterEach
    void removeFailures() {
        workspace.close();
        database.execute("DROP FUNCTION IF EXISTS inject_failure CASCADE");
    }

    @Test
    void publishesTheCompleteEnvelope() {
        UUID aggregate = UUID.randomUUID();
        UUID id = append(aggregate, "THING_HAPPENED");

        assertThat(publisher.publishDueEvents()).isEqualTo(1);

        ConsumerRecord<String, String> record = consume(1).getFirst();
        assertThat(record.key()).isEqualTo(aggregate.toString());
        assertThat(JsonPath.<Map<String, Object>>read(record.value(), "$")).containsExactly(
                Map.entry("eventId", id.toString()),
                Map.entry("eventType", "THING_HAPPENED"),
                Map.entry("schemaVersion", 1),
                Map.entry("workspaceId", WorkspaceContext.DEVELOPMENT.toString()),
                Map.entry("aggregateType", "THING"),
                Map.entry("aggregateId", aggregate.toString()),
                Map.entry("aggregateSequence", 1),
                Map.entry("correlationId", "correlation"),
                Map.entry("occurredAt", "2026-01-02T03:04:05.123456Z"),
                Map.entry("source", "test-service"),
                Map.entry("payload", Map.of("amount", "200.00")));
        assertThat(row(id)).containsEntry("status", "PUBLISHED").containsEntry("attempt_count", 1);
        assertThat(publisher.publishDueEvents()).isZero();
    }

    @Test
    void eventSharesTheTransactionOfItsChange() {
        assertThatThrownBy(() -> outbox.append(event(UUID.randomUUID(), "THING_HAPPENED")))
                .isInstanceOf(IllegalTransactionStateException.class);

        transaction.executeWithoutResult(status -> {
            outbox.append(event(UUID.randomUUID(), "THING_HAPPENED"));
            status.setRollbackOnly();
        });

        assertThat(store.backlog().pending()).isZero();
    }

    @Test
    void delayedEventKeepsItsOrderAndDelaysNoOtherAggregate() {
        UUID aggregate = UUID.randomUUID();
        UUID delayed = transaction.execute(status ->
                outbox.append(event(aggregate, "ONE"), Duration.ofSeconds(5)));
        UUID following = append(aggregate, "TWO");
        UUID other = append(UUID.randomUUID(), "ONE");

        assertThat(publisher.publishDueEvents()).isEqualTo(1);
        assertThat(row(other)).containsEntry("status", "PUBLISHED");
        assertThat(row(delayed)).containsEntry("status", "PENDING").containsEntry("attempt_count", 0);
        assertThat(row(following)).containsEntry("status", "PENDING").containsEntry("attempt_count", 0);

        clock.advance(Duration.ofSeconds(5));
        assertThat(publisher.publishDueEvents()).isEqualTo(2);
        assertThat(consume(3).stream().filter(record -> record.key().equals(aggregate.toString()))
                .map(OutboxIT::sequenceOf)).containsExactly(1L, 2L);
    }

    @Test
    void sequenceCountsEachAggregateSeparately() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        append(first, "ONE");
        append(second, "ONE");
        append(first, "TWO");

        assertThat(sequences(first)).containsExactly(1L, 2L);
        assertThat(sequences(second)).containsExactly(1L);
    }

    @Test
    void changesThatDoNotExcludeEachOtherCannotShareASequenceNumber() throws Exception {
        UUID aggregate = UUID.randomUUID();
        CountDownLatch appended = new CountDownLatch(1);
        CountDownLatch otherIsWaiting = new CountDownLatch(1);
        CompletableFuture<Void> first = CompletableFuture.runAsync(inWorkspace(
                () -> transaction.executeWithoutResult(status -> {
                    outbox.append(event(aggregate, "ONE"));
                    appended.countDown();
                    await(otherIsWaiting);
                })));
        await(appended);

        CompletableFuture<Void> second = CompletableFuture.runAsync(inWorkspace(() -> append(aggregate, "ONE")));
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> database.queryForObject(
                "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'", Integer.class) == 1);
        otherIsWaiting.countDown();

        first.get(10, TimeUnit.SECONDS);
        assertThatThrownBy(() -> second.get(10, TimeUnit.SECONDS)).hasCauseInstanceOf(DuplicateKeyException.class);
        assertThat(sequences(aggregate)).containsExactly(1L);
    }

    /** Other threads do not inherit the workspace. */
    private static Runnable inWorkspace(Runnable task) {
        return () -> {
            try (WorkspaceContext.Scope scope = WorkspaceContext.use(WorkspaceContext.DEVELOPMENT)) {
                task.run();
            }
        };
    }

    @Test
    void unavailableKafkaKeepsTheEventAndLeavesTheOthersAlone() {
        UUID first = append(UUID.randomUUID(), "ONE");
        UUID second = append(UUID.randomUUID(), "ONE");
        OutboxPublisher disconnected = publisherFor("localhost:1");

        assertThat(disconnected.publishDueEvents()).isZero();

        assertThat(row(first)).containsEntry("status", "PENDING").containsEntry("attempt_count", 1)
                .containsEntry("lease_owner", null);
        assertThat(row(first).get("last_error").toString()).contains("TimeoutException");
        assertThat(row(second)).containsEntry("attempt_count", 0);
        // The first event waits for its retry, so the next poll does not depend on it.
        assertThat(publisher.publishDueEvents()).isEqualTo(1);
        assertThat(row(second)).containsEntry("status", "PUBLISHED");
    }

    @Test
    void longOutageNeverTurnsIntoAPermanentFailure() {
        UUID id = append(UUID.randomUUID(), "ONE");
        database.update("UPDATE outbox_events SET attempt_count = 1000");

        publisherFor("localhost:1").publishDueEvents();

        assertThat(row(id)).containsEntry("status", "PENDING");
        clock.advance(properties.maxDelay());
        assertThat(publisher.publishDueEvents()).isEqualTo(1);
    }

    @Test
    void backlogIsPublishedInOrderAfterKafkaReturns() {
        UUID aggregate = UUID.randomUUID();
        append(aggregate, "WARM_UP");
        publisher.publishDueEvents();
        kafka.getDockerClient().pauseContainerCmd(kafka.getContainerId()).exec();
        try {
            IntStream.range(0, 20).forEach(i -> append(aggregate, "EVENT_" + i));
            assertThat(publisher.publishDueEvents()).isZero();
            assertThat(store.backlog().pending()).isEqualTo(20);
        }
        finally {
            kafka.getDockerClient().unpauseContainerCmd(kafka.getContainerId()).exec();
        }

        clock.advance(properties.maxDelay());
        assertThat(publisher.publishDueEvents()).isEqualTo(20);

        assertThat(store.backlog().pending()).isZero();
        // The send that timed out may have arrived as well, so duplicates are allowed here.
        assertThat(consumeAll().stream().map(OutboxIT::sequenceOf).distinct())
                .containsExactlyElementsOf(LongStream.rangeClosed(1, 21).boxed().toList());
    }

    @Test
    void crashBeforePublicationIsRecoveredWhenTheLeaseExpires() {
        UUID id = append(UUID.randomUUID(), "ONE");
        assertThat(store.claimNext()).isPresent();

        assertThat(publisher.publishDueEvents()).isZero();
        clock.advance(properties.leaseDuration());
        assertThat(publisher.publishDueEvents()).isEqualTo(1);

        assertThat(row(id)).containsEntry("status", "PUBLISHED").containsEntry("attempt_count", 2);
        assertThat(consume(1)).hasSize(1);
    }

    @Test
    void crashAfterAcknowledgementPublishesTheSameEventAgain() {
        UUID id = append(UUID.randomUUID(), "ONE");
        // The state left behind is the same as if the process stopped before this update.
        database.execute("""
                CREATE FUNCTION inject_failure() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    RAISE EXCEPTION 'injected failure';
                END;
                $$
                """);
        database.execute("CREATE TRIGGER inject_failure BEFORE UPDATE ON outbox_events FOR EACH ROW "
                + "WHEN (NEW.status = 'PUBLISHED') EXECUTE FUNCTION inject_failure()");
        assertThatThrownBy(publisher::publishDueEvents).isInstanceOf(DataAccessException.class);
        assertThat(row(id)).containsEntry("status", "PENDING");
        removeFailures();

        clock.advance(properties.leaseDuration());
        assertThat(publisher.publishDueEvents()).isEqualTo(1);

        List<ConsumerRecord<String, String>> records = consume(2);
        assertThat(records).extracting(ConsumerRecord::value).hasSize(2).containsOnly(records.getFirst().value());
        assertThat(JsonPath.<String>read(records.getFirst().value(), "$.eventId")).isEqualTo(id.toString());
        assertThat(row(id)).containsEntry("status", "PUBLISHED");
    }

    /** For example, when the service was down while a visitor reset the demo. */
    @Test
    void eventsThatWaitedAreStillPublishedForTheirOwnWorkspace() {
        UUID retired = UUID.randomUUID();
        database.update("INSERT INTO workspaces (id, kind, created_at) VALUES (?, 'DEMO', now())", retired);
        workspace.close();
        workspace = WorkspaceContext.use(retired);
        append(UUID.randomUUID(), "ONE");
        database.update("UPDATE workspaces SET retired_at = now() WHERE id = ?", retired);
        workspace.close();
        workspace = WorkspaceContext.use(WorkspaceContext.DEVELOPMENT);

        assertThat(publisher.publishDueEvents()).isEqualTo(1);

        assertThat(JsonPath.<String>read(consume(1).getFirst().value(), "$.workspaceId"))
                .isEqualTo(retired.toString());
    }

    @Test
    void stalePublisherCannotOverwriteTheNewerState() {
        UUID id = append(UUID.randomUUID(), "ONE");
        OutboxEvent stale = store.claimNext().orElseThrow();
        clock.advance(properties.leaseDuration());
        OutboxEvent current = store.claimNext().orElseThrow();

        assertThat(store.markPublished(stale)).isFalse();
        assertThat(store.scheduleRetry(stale, Duration.ZERO, "stale")).isFalse();
        assertThat(row(id)).containsEntry("lease_owner", current.leaseOwner());

        assertThat(store.markPublished(current)).isTrue();
        Map<String, Object> published = row(id);
        assertThat(store.markFailed(stale, "stale")).isFalse();
        assertThat(row(id)).isEqualTo(published);
    }

    /**
     * PostgreSQL finishes a statement whose client is gone. If the statement was waiting for a
     * lock, it takes effect as soon as the lock is free, although its process is dead. That is
     * harmless: Kafka had acknowledged the event, and the statement still checks the lease.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void lastStatementOfAKilledPublisherCountsOnlyWhileItsLeaseDoes(boolean takenOver) throws Exception {
        UUID id = append(UUID.randomUUID(), "ONE");
        OutboxEvent event = store.claimNext().orElseThrow();
        UUID newOwner = UUID.randomUUID();
        try (Connection blocker = connect(); Connection publisherSession = connect()) {
            blocker.setAutoCommit(false);
            JdbcTemplate blocking = new JdbcTemplate(new SingleConnectionDataSource(blocker, true));
            blocking.queryForList("SELECT id FROM outbox_events WHERE id = ? FOR UPDATE", id);
            int session = publisherSession.unwrap(PGConnection.class).getBackendPID();
            OutboxStore killed = new OutboxStore(
                    JdbcClient.create(new SingleConnectionDataSource(publisherSession, true)), clock,
                    properties.leaseDuration());
            CompletableFuture<Boolean> update = CompletableFuture.supplyAsync(() -> killed.markPublished(event));
            org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> sessions(session, "Lock") == 1);

            publisherSession.abort(Runnable::run);
            assertThatThrownBy(() -> update.get(10, TimeUnit.SECONDS)).hasCauseInstanceOf(DataAccessException.class);
            assertThat(sessions(session, "Lock")).isEqualTo(1);
            if (takenOver) {
                blocking.update("UPDATE outbox_events SET lease_owner = ? WHERE id = ?", newOwner, id);
            }
            blocker.commit();
            org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> sessions(session, "%") == 0);
        }

        assertThat(row(id)).containsEntry("status", takenOver ? "PENDING" : "PUBLISHED")
                .containsEntry("lease_owner", takenOver ? newOwner : null);
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(connection.getJdbcUrl(), connection.getUsername(),
                connection.getPassword());
    }

    private int sessions(int processId, String waitingFor) {
        return database.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE pid = ? "
                + "AND coalesce(wait_event_type, '') LIKE ?", Integer.class, processId, waitingFor);
    }

    @Test
    void laterEventWaitsForTheEarlierOnes() {
        UUID aggregate = UUID.randomUUID();
        append(aggregate, "ONE");
        append(aggregate, "TWO");
        clock.advance(Duration.ofMillis(1));
        UUID other = append(UUID.randomUUID(), "OTHER");

        OutboxEvent first = store.claimNext().orElseThrow();
        assertThat(first.eventType()).isEqualTo("ONE");
        assertThat(store.claimNext()).map(OutboxEvent::id).contains(other);
        assertThat(store.claimNext()).isEmpty();

        store.scheduleRetry(first, Duration.ofSeconds(10), "try later");
        assertThat(store.claimNext()).isEmpty();
        clock.advance(Duration.ofSeconds(10));
        OutboxEvent again = store.claimNext().orElseThrow();
        assertThat(again.id()).isEqualTo(first.id());
        store.markPublished(again);
        assertThat(store.claimNext()).map(OutboxEvent::eventType).contains("TWO");
    }

    @Test
    void refusedEventIsKeptForAnOperatorAndBlocksOnlyItsAggregate() {
        UUID aggregate = UUID.randomUUID();
        UUID refused = append(aggregate, "ONE");
        UUID blocked = append(aggregate, "TWO");
        UUID unrelated = append(UUID.randomUUID(), "OTHER");
        database.update("UPDATE outbox_events SET topic = 'not a valid topic' WHERE id = ?", refused);

        assertThat(publisher.publishDueEvents()).isEqualTo(1);
        assertThat(row(unrelated)).containsEntry("status", "PUBLISHED");
        assertThat(row(refused)).containsEntry("status", "PENDING");
        for (int i = 1; i < properties.maxAttempts(); i++) {
            clock.advance(properties.maxDelay());
            publisher.publishDueEvents();
        }

        assertThat(row(refused)).containsEntry("status", "FAILED").containsEntry("attempt_count", 3);
        assertThat(row(refused).get("last_error").toString()).contains("InvalidTopicException");
        clock.advance(Duration.ofDays(1));
        assertThat(publisher.publishDueEvents()).isZero();
        assertThat(row(blocked)).containsEntry("attempt_count", 0);

        // The documented way to retry, after the cause was corrected.
        database.update("UPDATE outbox_events SET topic = ? WHERE id = ?", topic, refused);
        database.update("UPDATE outbox_events SET status = 'PENDING', attempt_count = 0, next_attempt_at = now() "
                + "WHERE id = ? AND status = 'FAILED'", refused);
        assertThat(publisher.publishDueEvents()).isEqualTo(2);
        assertThat(consume(3).stream().filter(record -> record.key().equals(aggregate.toString()))
                .map(OutboxIT::sequenceOf)).containsExactly(1L, 2L);
    }

    @Test
    void concurrentPublishersShareTheWorkAndKeepTheOrder() throws Exception {
        List<UUID> aggregates = IntStream.range(0, 12).mapToObj(i -> UUID.randomUUID()).toList();
        for (int i = 0; i < 5; i++) {
            aggregates.forEach(aggregate -> append(aggregate, "EVENT"));
        }

        CyclicBarrier start = new CyclicBarrier(4);
        List<Callable<Integer>> instances = IntStream.range(0, 4).<Callable<Integer>>mapToObj(i -> () -> {
            OutboxPublisher instance = publisherFor(kafka.getBootstrapServers());
            start.await(10, TimeUnit.SECONDS);
            int published = 0;
            // An event may be unavailable because another instance holds the one before it.
            while (store.backlog().pending() > 0) {
                published += instance.publishDueEvents();
            }
            return published;
        }).toList();
        int total = 0;
        try (ExecutorService executor = Executors.newFixedThreadPool(4)) {
            for (Future<Integer> result : executor.invokeAll(instances, 60, TimeUnit.SECONDS)) {
                total += result.get();
            }
        }

        assertThat(total).isEqualTo(60);
        List<ConsumerRecord<String, String>> records = consumeAll();
        assertThat(records).hasSize(60);
        assertThat(records.stream().collect(Collectors.groupingBy(ConsumerRecord::key,
                Collectors.mapping(OutboxIT::sequenceOf, Collectors.toList())))).hasSize(12)
                .allSatisfy((key, sequences) -> assertThat(sequences).containsExactly(1L, 2L, 3L, 4L, 5L));
        assertThat(database.queryForList("SELECT DISTINCT attempt_count FROM outbox_events", Integer.class))
                .containsExactly(1);
    }

    @Test
    void metricsDescribeTheBacklog() {
        double publishedBefore = meters.get("payengine.outbox.published").counter().count();
        append(UUID.randomUUID(), "ONE");
        append(UUID.randomUUID(), "ONE");
        clock.advance(Duration.ofSeconds(90));
        gauges.sample();

        assertThat(meters.get("payengine.outbox.pending").gauge().value()).isEqualTo(2);
        assertThat(meters.get("payengine.outbox.oldest.age").gauge().value()).isEqualTo(90);

        publisher.publishDueEvents();
        gauges.sample();

        assertThat(meters.get("payengine.outbox.pending").gauge().value()).isZero();
        assertThat(meters.get("payengine.outbox.oldest.age").gauge().value()).isZero();
        assertThat(meters.get("payengine.outbox.published").counter().count()).isEqualTo(publishedBefore + 2);
        assertThat(meters.get("payengine.outbox.publication").timer().count()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void failuresAndRetriesAreCounted() {
        append(UUID.randomUUID(), "ONE");
        MeterRegistry registry = new SimpleMeterRegistry();
        OutboxPublisher disconnected = publisherFor("localhost:1", registry);
        disconnected.publishDueEvents();
        clock.advance(properties.maxDelay());
        disconnected.publishDueEvents();

        assertThat(registry.get("payengine.outbox.failures").counter().count()).isEqualTo(2);
        assertThat(registry.get("payengine.outbox.retries").counter().count()).isEqualTo(1);
    }

    @Test
    void consumersCanLinkToARecordedCauseAndToNothingElse() throws Exception {
        append(UUID.randomUUID(), "FIRST");
        publisher.publishDueEvents();
        assertThat(EventTraces.causeOf(consume(1).getFirst())).isNull();

        String cause = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
        EventSender sender = new EventSender(
                new java.util.HashMap<>(Map.of("bootstrap.servers", kafka.getBootstrapServers())),
                JsonMapper.builder().build(), "test-service", new SimpleMeterRegistry());
        append(UUID.randomUUID(), "SECOND");
        sender.send(store.claimNext().orElseThrow(), cause);
        sender.destroy();
        assertThat(consume(2)).filteredOn(record -> record.value().contains("SECOND")).singleElement()
                .satisfies(record -> assertThat(EventTraces.causeOf(record)).isEqualTo(cause));
    }

    @Test
    void bothServicesCreateTheSameTable() throws Exception {
        assertThat(Files.readString(OutboxTestApplication.migration("ledger-service", "V5__create_outbox.sql")))
                .isEqualTo(Files.readString(OutboxTestApplication.migration("payment-service", "V4__create_outbox.sql")));
        assertThat(Files.readString(OutboxTestApplication.migration("ledger-service", "V9__link_outbox_traces.sql")))
                .isEqualTo(Files.readString(OutboxTestApplication.migration("payment-service", "V12__link_outbox_traces.sql")));
    }

    private OutboxPublisher publisherFor(String servers) {
        return publisherFor(servers, new SimpleMeterRegistry());
    }

    private OutboxPublisher publisherFor(String servers, MeterRegistry registry) {
        OutboxStore ownStore = new OutboxStore(jdbc, clock, properties.leaseDuration());
        EventSender sender = new EventSender(new java.util.HashMap<>(Map.of("bootstrap.servers", servers)),
                JsonMapper.builder().build(), "test-service", registry);
        return new OutboxPublisher(ownStore, sender, properties, new OutboxMetrics(registry), Spans.none());
    }

    private UUID append(UUID aggregate, String type) {
        return transaction.execute(status -> outbox.append(event(aggregate, type)));
    }

    private NewEvent event(UUID aggregate, String type) {
        return new NewEvent(topic, "THING", aggregate, type, 1, "correlation",
                Instant.parse("2026-01-02T03:04:05.123456Z"), Map.of("amount", "200.00"));
    }

    private Map<String, Object> row(UUID id) {
        return database.queryForMap("SELECT * FROM outbox_events WHERE id = ?", id);
    }

    private List<Long> sequences(UUID aggregate) {
        return database.queryForList("SELECT aggregate_sequence FROM outbox_events WHERE aggregate_id = ? "
                + "ORDER BY aggregate_sequence", Long.class, aggregate);
    }

    private static long sequenceOf(ConsumerRecord<String, String> record) {
        return JsonPath.<Number>read(record.value(), "$.aggregateSequence").longValue();
    }

    private List<ConsumerRecord<String, String>> consume(int expected) {
        List<ConsumerRecord<String, String>> records = consumeAll();
        assertThat(records).hasSize(expected);
        return records;
    }

    /** Everything in the topic, in order within each partition. */
    private List<ConsumerRecord<String, String>> consumeAll() {
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(
                Map.of("bootstrap.servers", kafka.getBootstrapServers()), new StringDeserializer(),
                new StringDeserializer())) {
            List<TopicPartition> partitions = IntStream.range(0, 3).mapToObj(i -> new TopicPartition(topic, i)).toList();
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            Map<TopicPartition, Long> ends = consumer.endOffsets(partitions);
            List<ConsumerRecord<String, String>> records = new ArrayList<>();
            while (partitions.stream().anyMatch(partition -> consumer.position(partition) < ends.get(partition))) {
                consumer.poll(Duration.ofMillis(200)).forEach(records::add);
            }
            return records;
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        }
        catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }
}
