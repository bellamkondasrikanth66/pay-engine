package com.payengine.payment.metrics;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.payengine.observability.Committed;
import com.payengine.observability.SampledGauges;
import com.payengine.observability.SampledGauges.Source;
import com.payengine.payment.exception.ErrorCode;
import com.payengine.payment.idempotency.ClientOperation;
import com.payengine.payment.payment.Payment;
import com.payengine.payment.payment.PaymentStatus;
import com.payengine.payment.refund.Refund;
import com.payengine.payment.refund.RefundStatus;
import com.payengine.payment.workflow.Leases.WorkType;
import com.payengine.workspace.WorkspaceContext;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Three kinds of measurements that must not be confused: requests, which can be repetitions; committed
 * changes of status, of which a payment has several; and finished payments, of which each one counts
 * once. None of them is the truth about money, which only the ledger knows.
 */
@Component
public class PaymentMetrics {

    private static final String CHANGES = "payengine.payments.status.changes";

    private static final String REFUND_CHANGES = "payengine.refunds.status.changes";

    private static final String DURATION = "payengine.payments.duration";

    private static final String DIRECT = "DIRECT";

    private static final String RECOVERED = "RECOVERED";

    private final MeterRegistry registry;

    PaymentMetrics(MeterRegistry registry, SampledGauges gauges, JdbcClient jdbc, Clock clock) {
        this.registry = registry;
        // Registered at once, because nobody can see that a counter has grown if it starts with its first value.
        for (boolean simulated : new boolean[]{false, true}) {
            for (PaymentStatus status : PaymentStatus.values()) {
                if (status != PaymentStatus.REFUND_PENDING && status != PaymentStatus.REFUNDED) {
                    changes(CHANGES, status, simulated);
                }
            }
            for (String path : List.of(DIRECT, RECOVERED)) {
                finished(DURATION, PaymentStatus.COMPLETED, path, simulated);
                finished(DURATION, PaymentStatus.REJECTED, path, simulated);
                finished(DURATION, PaymentStatus.FAILED, path, simulated);
            }
        }
        for (RefundStatus status : RefundStatus.values()) {
            changes(REFUND_CHANGES, status, false);
        }
        for (ClientOperation operation : ClientOperation.values()) {
            replays(operation);
        }
        for (WorkType type : WorkType.values()) {
            recoveries(type);
            describeUnresolved(gauges, jdbc, clock, type);
        }
        refusals(ErrorCode.IDEMPOTENCY_CONFLICT);
    }

    /** Counts when the transaction of the change is committed. */
    public void statusChanged(Payment payment) {
        PaymentStatus status = payment.getStatus();
        boolean simulated = payment.hasControlledFailure();
        String path = payment.isReviewed() ? "REVIEWED" : payment.isRecovered() ? RECOVERED : DIRECT;
        Duration duration = Duration.between(payment.getCreatedAt(), payment.getUpdatedAt());
        boolean finished = status == PaymentStatus.COMPLETED || status.next().isEmpty();
        Committed.count(() -> {
            changes(CHANGES, status, simulated).increment();
            if (finished) {
                finished(DURATION, status, path, simulated).record(duration);
            }
        });
    }

    /** Counts when the transaction of the change is committed. */
    public void statusChanged(Refund refund) {
        RefundStatus status = refund.getStatus();
        boolean simulated = refund.getPayment().hasControlledFailure();
        String path = refund.isRecovered() ? RECOVERED : DIRECT;
        Duration duration = Duration.between(refund.getCreatedAt(), refund.getUpdatedAt());
        boolean finished = status.next().isEmpty();
        Committed.count(() -> {
            changes(REFUND_CHANGES, status, simulated).increment();
            if (finished) {
                finished("payengine.refunds.duration", status, path, simulated).record(duration);
            }
        });
    }

    /** A request that was recognized as a repetition and has had no effect. */
    public void replayed(ClientOperation operation) {
        replays(operation).increment();
    }

    public void refused(ErrorCode code) {
        refusals(code).increment();
    }

    public void recoveryStarted(WorkType type) {
        recoveries(type).increment();
    }

    private Counter changes(String name, Enum<?> status, boolean simulated) {
        return Counter.builder(name).description("Committed changes to a status")
                .tags("status", status.name(), "controlled_failure", Boolean.toString(simulated)).register(registry);
    }

    private Timer finished(String name, Enum<?> status, String path, boolean simulated) {
        return Timer.builder(name).description("From the request to the final status, once for each one that is finished")
                .tags("status", status.name(), "path", path, "controlled_failure", Boolean.toString(simulated))
                .register(registry);
    }

    private Counter replays(ClientOperation operation) {
        return Counter.builder("payengine.idempotency.replays")
                .description("Requests that were answered with the result of an earlier, identical one")
                .tag("operation", operation.name()).register(registry);
    }

    private Counter refusals(ErrorCode code) {
        return Counter.builder("payengine.payments.requests.refused").description("Requests that were not accepted")
                .tag("code", code.name()).register(registry);
    }

    private Counter recoveries(WorkType type) {
        return Counter.builder("payengine.recovery.attempts").description("Work that a recovery worker took up")
                .tag("type", type.name()).register(registry);
    }

    private record Unresolved(long count, Duration age) {
    }

    /** Uses the index of due work and the one of held payments. Finished ones are never read. */
    private static void describeUnresolved(SampledGauges gauges, JdbcClient jdbc, Clock clock, WorkType type) {
        String table = type == WorkType.PAYMENT ? "payments" : "refunds";
        Source<Map<String, Unresolved>> unresolved = gauges.from(() -> WorkspaceContext.acrossAll(() -> jdbc.sql("""
                SELECT CASE WHEN status IN ('FRAUD_REVIEW', 'MANUAL_REVIEW') THEN status ELSE 'AUTOMATIC' END AS owner,
                    count(*) AS number, min(created_at) AS oldest
                FROM %s
                WHERE COALESCE(lease_expires_at, next_retry_at) IS NOT NULL
                   OR status IN ('FRAUD_REVIEW', 'MANUAL_REVIEW')
                GROUP BY 1
                """.formatted(table)).query((row, number) -> Map.entry(row.getString("owner"), read(row, clock))).list()
                .stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue))));
        for (String owner : type == WorkType.PAYMENT ? new String[] {"AUTOMATIC", "FRAUD_REVIEW", "MANUAL_REVIEW"}
                : new String[] {"AUTOMATIC", "MANUAL_REVIEW"}) {
            Tags tags = Tags.of("type", type.name(), "state", owner);
            Function<Map<String, Unresolved>, Unresolved> part =
                    all -> all.getOrDefault(owner, new Unresolved(0, Duration.ZERO));
            unresolved.gauge("payengine.recovery.unresolved", "Payments and refunds without a final status", null, tags,
                            all -> part.apply(all).count())
                    .gauge("payengine.recovery.unresolved.oldest.age", "Age of the oldest of them", "seconds", tags,
                            all -> part.apply(all).age().toMillis() / 1000.0);
        }
    }

    private static Unresolved read(ResultSet row, Clock clock) throws SQLException {
        Duration age = Duration.between(row.getObject("oldest", OffsetDateTime.class).toInstant(), clock.instant());
        return new Unresolved(row.getLong("number"), age.isNegative() ? Duration.ZERO : age);
    }
}
