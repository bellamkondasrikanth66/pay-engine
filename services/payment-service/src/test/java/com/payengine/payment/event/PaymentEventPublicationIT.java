package com.payengine.payment.event;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import com.jayway.jsonpath.JsonPath;
import com.payengine.outbox.OutboxPublisher;
import com.payengine.payment.client.FraudDecision;
import com.payengine.payment.recovery.RecoveryWorker;
import com.payengine.payment.support.AccountServiceStub;
import com.payengine.payment.support.EventContract;
import com.payengine.payment.support.FraudServiceStub;
import com.payengine.payment.support.IntegrationTest;
import com.payengine.payment.support.LedgerStub;
import com.payengine.payment.support.LedgerStub.Fault;
import com.payengine.payment.support.MutableClock;
import com.payengine.payment.support.PaymentDatabase;
import com.payengine.payment.support.PaymentTestClient;
import com.payengine.payment.workflow.RecoveryProperties;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.kafka.KafkaContainer;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static com.payengine.payment.support.PaymentTestClient.body;
import static com.payengine.payment.support.PaymentTestClient.newKey;
import static org.assertj.core.api.Assertions.assertThat;

/** The way of an event from a payment to a real Kafka broker. */
@IntegrationTest
class PaymentEventPublicationIT {

    // Lives as long as the application context, which other tests of this class share.
    private static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.4.0")
            .withEnv("KAFKA_HEAP_OPTS", "-Xms256m -Xmx256m")
            .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false");

    @DynamicPropertySource
    static void connect(DynamicPropertyRegistry registry) {
        KAFKA.start();
        registry.add("KAFKA_BOOTSTRAP_SERVERS", KAFKA::getBootstrapServers);
    }

    @Autowired
    private PaymentTestClient payments;

    @Autowired
    private AccountServiceStub accounts;

    @Autowired
    private LedgerStub ledger;

    @Autowired
    private FraudServiceStub fraud;

    @Autowired
    private PaymentDatabase database;

    @Autowired
    private RecoveryWorker worker;

    @Autowired
    private RecoveryProperties recovery;

    @Autowired
    private OutboxPublisher publisher;

    @Autowired
    private MutableClock clock;

    @BeforeAll
    static void createTopic() throws Exception {
        KAFKA.start();
        try (Admin admin = Admin.create(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()))) {
            admin.createTopics(List.of(new NewTopic(PaymentEvents.TOPIC, 3, (short) 1))).all()
                    .get(30, TimeUnit.SECONDS);
        }
    }

    @BeforeEach
    void reset() {
        payments.reset();
    }

    @Test
    void everyKindOfEventFollowsTheContract() {
        List<String> ids = new ArrayList<>();
        ids.add(payments.pay("200").id());
        payments.refund(ids.getFirst());
        ids.add(payments.pay("200").id());
        ledger.failNext(new Fault.Problem(422, "INSUFFICIENT_FUNDS"));
        payments.refund(ids.get(1));
        ledger.failNext(new Fault.Problem(422, "INSUFFICIENT_FUNDS"));
        ids.add(payments.pay("200").get("$.payment.id"));
        fraud.decide(FraudDecision.REVIEW);
        String held = payments.pay("200").id();
        fraud.decide(FraudDecision.ALLOW);
        // Three operations that end after all retries: refund review, payment review and failures.
        ids.add(payments.pay("200").id());
        ids.add(payments.pay("200").id());
        ledger.failNext(new Fault.LostResponse());
        ledger.lookupUnavailable(true);
        payments.refund(ids.get(3));
        ledger.failNext(new Fault.LostResponse());
        ids.add(payments.pay("200").id());
        ledger.failAlways(new Fault.Problem(503, "LEDGER_BUSY"));
        payments.refund(ids.get(4));
        ids.add(payments.pay("200").id());
        for (int i = 0; i < recovery.maxAttempts(); i++) {
            clock.advance(recovery.maxDelay());
            worker.recoverDueWork();
        }

        ids.add(held);
        ledger.behaveNormally();
        payments.review(held, "approve");
        fraud.decide(FraudDecision.REVIEW);
        ids.add(payments.pay("200").id());
        payments.review(ids.getLast(), "reject");

        publishAll();

        List<String> events = ids.stream().flatMap(id -> published(id).stream()).toList();
        assertThat(events).allSatisfy(EventContract::assertFollowsContract);
        assertThat(events.stream().map(event -> JsonPath.<String>read(event, "$.eventType")).distinct())
                .containsExactlyInAnyOrder(java.util.Arrays.stream(PaymentEventType.values()).map(Enum::name)
                        .toArray(String[]::new));
    }

    @Test
    void eventsOfOnePaymentArriveInOrder() {
        String id = payments.pay("200").id();
        payments.refund(id);
        publishAll();

        assertThat(published(id).stream().map(event -> JsonPath.<String>read(event, "$.eventType"))).containsExactly(
                "PAYMENT_INITIATED", "PAYMENT_COMPLETED", "REFUND_INITIATED", "REFUND_COMPLETED");
    }

    @Test
    void paymentsSucceedWhileKafkaIsUnavailable() {
        publishAll();
        UUID source = accounts.openAccount();
        String request = body(source, accounts.openAccount(), "200");
        String key = newKey();
        String id;
        KAFKA.getDockerClient().pauseContainerCmd(KAFKA.getContainerId()).exec();
        try {
            id = payments.pay(key, request).assertStatus(201, "COMPLETED").id();
            assertThat(publisher.publishDueEvents()).isZero();
            payments.pay(key, request).assertStatus(200, "COMPLETED");
            assertThat(database.asOwner().queryForObject("SELECT count(*) FROM outbox_events WHERE aggregate_id = ? "
                    + "AND status = 'PENDING'", Integer.class, UUID.fromString(id))).isEqualTo(2);
        }
        finally {
            KAFKA.getDockerClient().unpauseContainerCmd(KAFKA.getContainerId()).exec();
        }

        clock.advance(Duration.ofMinutes(1));
        publishAll();

        // The send that timed out may have arrived too. Its event ID shows that it is the same.
        assertThat(published(id).stream().map(event -> JsonPath.<String>read(event, "$.eventId")).distinct())
                .hasSize(2);
        assertThat(ledger.transfersFrom(source)).isEqualTo(1);
    }

    private void publishAll() {
        int published;
        do {
            published = publisher.publishDueEvents();
        }
        while (published > 0);
        assertThat(database.asOwner().queryForObject(
                "SELECT count(*) FROM outbox_events WHERE status <> 'PUBLISHED'", Integer.class)).isZero();
    }

    /** The payment's events in the order in which its partition holds them. */
    private static List<String> published(String paymentId) {
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(
                Map.of("bootstrap.servers", KAFKA.getBootstrapServers()), new StringDeserializer(),
                new StringDeserializer())) {
            List<TopicPartition> partitions = IntStream.range(0, 3)
                    .mapToObj(i -> new TopicPartition(PaymentEvents.TOPIC, i)).toList();
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            Map<TopicPartition, Long> ends = consumer.endOffsets(partitions);
            List<ConsumerRecord<String, String>> records = new ArrayList<>();
            while (partitions.stream().anyMatch(partition -> consumer.position(partition) < ends.get(partition))) {
                consumer.poll(Duration.ofMillis(200)).forEach(records::add);
            }
            return records.stream().filter(record -> paymentId.equals(record.key())).map(ConsumerRecord::value)
                    .toList();
        }
    }
}
