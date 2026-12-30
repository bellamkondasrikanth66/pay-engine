package com.payengine.payment.payment;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import com.payengine.payment.money.Currency;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Calculates statistics with one query, so that all figures describe the same moment. */
@Service
class PaymentSummaryService {

    private static final OffsetDateTime EARLIEST = OffsetDateTime.of(1, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);

    private static final OffsetDateTime LATEST = OffsetDateTime.of(9999, 12, 31, 0, 0, 0, 0, ZoneOffset.UTC);

    private final JdbcClient jdbc;

    PaymentSummaryService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * A payment has a completion time exactly if the ledger confirmed its transfer. The time
     * is kept after a refund, so a refunded payment still counts as processed.
     */
    PaymentSummaryResponse summarize(PaymentSummaryRequest period) {
        return jdbc.sql("""
                SELECT total, completed, refunded, rejected, failed, manual_review, fraud_review,
                       total - completed - refunded - rejected - failed - manual_review - fraud_review AS pending,
                       processed_amount, refunded_amount, processed_amount - refunded_amount AS net_amount,
                       ROUND(100.0 * succeeded / NULLIF(succeeded + rejected + failed, 0), 2) AS success_rate
                FROM (
                    SELECT COUNT(*) AS total,
                           COUNT(*) FILTER (WHERE status IN ('COMPLETED', 'REFUND_PENDING')) AS completed,
                           COUNT(*) FILTER (WHERE status = 'REFUNDED') AS refunded,
                           COUNT(*) FILTER (WHERE status = 'REJECTED') AS rejected,
                           COUNT(*) FILTER (WHERE status = 'FAILED') AS failed,
                           COUNT(*) FILTER (WHERE status = 'MANUAL_REVIEW') AS manual_review,
                           COUNT(*) FILTER (WHERE status = 'FRAUD_REVIEW') AS fraud_review,
                           COUNT(completed_at) AS succeeded,
                           COALESCE(SUM(amount) FILTER (WHERE completed_at IS NOT NULL), 0.00) AS processed_amount,
                           COALESCE(SUM(amount) FILTER (WHERE status = 'REFUNDED'), 0.00) AS refunded_amount
                    FROM payments
                    WHERE created_at >= :from AND created_at < :to
                ) totals
                """)
                .param("from", timeOr(period.from(), EARLIEST))
                .param("to", timeOr(period.to(), LATEST))
                .query((row, number) -> new PaymentSummaryResponse(
                        row.getLong("total"),
                        row.getLong("completed"),
                        row.getLong("refunded"),
                        row.getLong("rejected"),
                        row.getLong("failed"),
                        row.getLong("pending"),
                        row.getLong("manual_review"),
                        row.getLong("fraud_review"),
                        row.getObject("processed_amount", BigDecimal.class),
                        row.getObject("refunded_amount", BigDecimal.class),
                        row.getObject("net_amount", BigDecimal.class),
                        Currency.USD,
                        row.getObject("success_rate", BigDecimal.class)))
                .single();
    }

    private static OffsetDateTime timeOr(Instant time, OffsetDateTime fallback) {
        return time == null ? fallback : time.atOffset(ZoneOffset.UTC);
    }
}
