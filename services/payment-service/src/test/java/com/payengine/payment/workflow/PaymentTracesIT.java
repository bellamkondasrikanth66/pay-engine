package com.payengine.payment.workflow;

import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import com.payengine.observability.RecordedSpans;
import com.payengine.payment.recovery.RecoveryWorker;
import com.payengine.payment.support.AccountServiceStub;
import com.payengine.payment.support.IntegrationTest;
import com.payengine.payment.support.LedgerStub;
import com.payengine.payment.support.MutableClock;
import com.payengine.payment.support.PaymentDatabase;
import com.payengine.payment.support.PaymentTestClient;
import com.payengine.payment.support.PaymentTestClient.Response;
import com.payengine.workspace.Workspaces;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.trace.data.SpanData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;

import static com.payengine.payment.support.PaymentTestClient.body;
import static com.payengine.payment.support.PaymentTestClient.newKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** What a trace of a payment looks like, and what it never contains. */
@IntegrationTest
@RecordedSpans.Enabled
class PaymentTracesIT {

    @Autowired
    private PaymentTestClient payments;

    @Autowired
    private AccountServiceStub accounts;

    @Autowired
    private LedgerStub ledger;

    @Autowired
    private Workspaces workspaces;

    @Autowired
    private RecoveryWorker worker;

    @Autowired
    private RecoveryProperties recovery;

    @Autowired
    private MutableClock clock;

    @Autowired
    private PaymentDatabase database;

    @Autowired
    private RecordedSpans spans;

    private UUID source;

    private UUID destination;

    @BeforeEach
    void clear() {
        payments.reset();
        source = accounts.openAccount();
        destination = accounts.openAccount();
        spans.clear();
    }

    @Test
    void aPaymentShowsTheCallsItWaitedFor() {
        String key = newKey();
        payments.pay(key, body(source, destination, "120.00")).assertStatus(201, "COMPLETED");

        SpanData payment = only("payment.create");
        assertThat(tag(payment, "payment.status")).isEqualTo("COMPLETED");
        assertThat(tag(payment, "replayed")).isEqualTo("false");
        assertThat(tag(payment, "correlation.id")).isNotBlank();
        assertThat(spans.childrenOf(payment)).extracting(SpanData::getName)
                .contains("account.validate", "fraud.assess", "ledger.post");
        SpanData posting = only("ledger.post");
        assertThat(tag(posting, "outcome")).isEqualTo("SUCCEEDED");
        // The ledger continues the trace from here.
        SpanData call = spans.childrenOf(posting).getFirst();
        assertThat(ledger.postingRequestsFor(source).getFirst().traceparent())
                .startsWith("00-" + call.getTraceId() + "-" + call.getSpanId());

        // A repeated request changes nothing, and its trace says so.
        spans.clear();
        payments.pay(key, body(source, destination, "120.00")).assertStatus(200, "COMPLETED");
        assertThat(tag(only("payment.create"), "replayed")).isEqualTo("true");
        assertThat(spans.named("ledger.post")).isEmpty();
    }

    @Test
    void recoveryIsATraceOfItsOwnThatLinksToTheRequest() {
        UUID workspace = UUID.randomUUID();
        workspaces.register(workspace);
        String caller = "account-service:test-only-0123456789-ACCOUNT_SERVICE_SECRET";
        payments.send(post("/api/v1/payments").header("Idempotency-Key", newKey())
                .header("Authorization", "Basic " + Base64.getEncoder().encodeToString(caller.getBytes()))
                .header("X-Workspace-Id", workspace).header("X-Controlled-Failure", "LEDGER_RESPONSE_LOST"),
                body(source, destination, "10.00")).assertStatus(202, "PENDING_CONFIRMATION");
        SpanData request = only("payment.create");
        assertThat(tag(request, "controlled.failure")).isEqualTo("LEDGER_RESPONSE_LOST");

        clock.advance(recovery.maxDelay().plus(Duration.ofSeconds(1)));
        worker.recoverDueWork();

        SpanData recovered = only("payment.recover");
        assertThat(recovered.getTraceId()).isNotEqualTo(request.getTraceId());
        assertThat(recovered.getLinks()).singleElement().satisfies(link ->
                assertThat(link.getSpanContext().getSpanId()).isEqualTo(request.getSpanId()));
        assertThat(tag(recovered, "correlation.id")).isEqualTo(tag(request, "correlation.id"));
        assertThat(spans.childrenOf(recovered)).extracting(SpanData::getName).contains("ledger.look-up");
    }

    @Test
    void eventsKeepTheSpanThatCausedThem() {
        String id = payments.pay(newKey(), body(source, destination, "35.00")).assertStatus(201, "COMPLETED").id();

        SpanData payment = only("payment.create");
        assertThat(causes("SELECT trace_parent FROM payments WHERE id = ?", id))
                .containsExactly(RecordedSpans.traceparent(payment));
        assertThat(causes("SELECT trace_parent FROM outbox_events WHERE aggregate_id = ?", id)).isNotEmpty()
                .allSatisfy(cause -> assertThat(cause).contains(payment.getTraceId()));
    }

    @Test
    void nothingThatIdentifiesSomebodyIsRecorded() {
        String key = "secret-key-" + UUID.randomUUID();
        Response payment = payments.pay(key, body(source, destination, "4321.09"));
        payments.status(payment.id());

        assertThat(spans.all()).isNotEmpty();
        assertThat(spans.all().toString()).doesNotContain(key, source.toString(), destination.toString(),
                payment.id(), "4321.09", "Basic ", "test-only-").doesNotContainIgnoringCase("insert into");
    }

    private List<String> causes(String sql, String id) {
        return database.asOwner().queryForList(sql, String.class, UUID.fromString(id));
    }

    private SpanData only(String name) {
        assertThat(spans.named(name)).hasSize(1);
        return spans.named(name).getFirst();
    }

    private static String tag(SpanData span, String name) {
        return span.getAttributes().get(AttributeKey.stringKey(name));
    }
}
