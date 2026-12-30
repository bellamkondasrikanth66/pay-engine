package com.payengine.fraud.activity;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.payengine.fraud.rule.ActivityQuery;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * What is known about the payments of each account. There is one row per payment. The
 * assessment fills in the attempt and the payment's events fill in the outcome, in whichever
 * order they arrive, so a payment can never be counted twice.
 */
@Repository
public class PaymentActivity {

    private final JdbcClient jdbc;

    PaymentActivity(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Answers all questions with one statement. Attempts are complete only while the caller
     * holds the lock on the account. Failures are as recent as the events received so far.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<ActivityQuery, BigDecimal> measure(UUID accountId, UUID destinationAccountId, Instant now,
            Set<ActivityQuery> queries) {
        if (queries.isEmpty()) {
            return Map.of();
        }
        List<ActivityQuery> ordered = new ArrayList<>(queries);
        List<String> columns = new ArrayList<>();
        Map<String, Object> parameters = new HashMap<>();
        for (int i = 0; i < ordered.size(); i++) {
            columns.add("(" + sql(ordered.get(i).metric()).formatted(i) + ")");
            parameters.put("since" + i, utc(now.minus(ordered.get(i).window())));
        }
        parameters.put("account", accountId);
        parameters.put("destination", destinationAccountId);
        return jdbc.sql("SELECT " + String.join(", ", columns)).params(parameters).query((row, number) -> {
            Map<ActivityQuery, BigDecimal> values = new HashMap<>();
            for (int i = 0; i < ordered.size(); i++) {
                values.put(ordered.get(i), row.getBigDecimal(i + 1));
            }
            return values;
        }).single();
    }

    /** Each question has its own subquery, because each one reads a different range of an index. */
    private static String sql(ActivityQuery.Metric metric) {
        return switch (metric) {
            case ATTEMPTS -> """
                    SELECT count(*) FROM payment_activity
                    WHERE source_account_id = :account AND assessed_at > :since%d
                    """;
            case ATTEMPTED_VOLUME -> """
                    SELECT coalesce(sum(amount), 0.00) FROM payment_activity
                    WHERE source_account_id = :account AND assessed_at > :since%d
                    """;
            case OTHER_BENEFICIARIES -> """
                    SELECT count(DISTINCT destination_account_id) FROM payment_activity
                    WHERE source_account_id = :account AND assessed_at > :since%d
                      AND destination_account_id <> :destination
                    """;
            case QUALIFYING_FAILURES -> """
                    SELECT count(*) FROM payment_activity
                    WHERE source_account_id = :account AND outcome_at > :since%d AND qualifying_failure
                    """;
        };
    }

    /** Belongs to the transaction that stores the assessment. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordAttempt(UUID paymentId, UUID sourceAccountId, UUID destinationAccountId, BigDecimal amount,
            String currency, Instant assessedAt) {
        jdbc.sql("""
                INSERT INTO payment_activity (payment_id, source_account_id, destination_account_id, amount, currency,
                    assessed_at, qualifying_failure)
                VALUES (:paymentId, :source, :destination, :amount, :currency, :at, FALSE)
                ON CONFLICT (payment_id) DO UPDATE SET assessed_at = excluded.assessed_at
                """)
                .param("paymentId", paymentId)
                .param("source", sourceAccountId)
                .param("destination", destinationAccountId)
                .param("amount", amount)
                .param("currency", currency)
                .param("at", utc(assessedAt))
                .update();
    }

    /**
     * Belongs to the transaction that marks the event as processed. A payment ends only once,
     * so the first outcome stays.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordOutcome(UUID paymentId, UUID sourceAccountId, UUID destinationAccountId, BigDecimal amount,
            String currency, PaymentOutcome outcome, String reasonCode, Instant occurredAt) {
        jdbc.sql("""
                INSERT INTO payment_activity (payment_id, source_account_id, destination_account_id, amount, currency,
                    outcome, outcome_reason, outcome_at, qualifying_failure)
                VALUES (:paymentId, :source, :destination, :amount, :currency, :outcome, :reason, :at, :qualifying)
                ON CONFLICT (payment_id) DO UPDATE
                SET outcome = excluded.outcome, outcome_reason = excluded.outcome_reason,
                    outcome_at = excluded.outcome_at, qualifying_failure = excluded.qualifying_failure
                WHERE payment_activity.outcome IS NULL
                """)
                .param("paymentId", paymentId)
                .param("source", sourceAccountId)
                .param("destination", destinationAccountId)
                .param("amount", amount)
                .param("currency", currency)
                .param("outcome", outcome.name())
                .param("reason", reasonCode)
                .param("at", utc(occurredAt))
                .param("qualifying", outcome.isQualifyingFailure(reasonCode))
                .update();
    }

    private static OffsetDateTime utc(Instant time) {
        return time.atOffset(ZoneOffset.UTC);
    }
}
