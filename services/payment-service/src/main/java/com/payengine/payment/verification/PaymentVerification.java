package com.payengine.payment.verification;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import com.payengine.payment.money.Currency;
import com.payengine.payment.payment.PaymentStatus;
import com.payengine.payment.refund.RefundStatus;
import com.payengine.payment.verification.PaymentScanRequest.ScanOrder;
import com.payengine.payment.verification.VerificationPayment.Refund;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lets other services verify payments without access to this database. It only reads. Each
 * answer describes one moment, so a payment, its refunds and its event number fit together.
 */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class PaymentVerification {

    private static final String PAYMENTS = """
            SELECT payment.*, (
                SELECT COALESCE(MAX(event.aggregate_sequence), 0) FROM outbox_events event
                WHERE event.aggregate_type = 'PAYMENT' AND event.aggregate_id = payment.id) AS event_sequence
            FROM payments payment
            """;

    private final JdbcClient jdbc;

    PaymentVerification(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public PaymentScanPage scan(PaymentScanRequest request) {
        ScanCursor after = request.after();
        String column = "payment." + request.by().column();
        List<Row> rows = jdbc.sql(PAYMENTS + """
                WHERE %1$s < :to
                  AND (CAST(:from AS timestamptz) IS NULL OR %1$s >= :from)
                  AND (CAST(:afterTime AS timestamptz) IS NULL
                       OR (%1$s, payment.id) > (:afterTime, CAST(:afterId AS uuid)))
                ORDER BY %1$s, payment.id
                LIMIT :size
                """.formatted(column))
                .param("to", utc(request.to()), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("from", utc(request.from()), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("afterTime", after == null ? null : utc(after.time()), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("afterId", after == null ? null : after.id(), Types.OTHER)
                .param("size", request.size())
                .query(PaymentVerification::toRow).list();
        Row last = rows.size() < request.size() ? null : rows.getLast();
        return new PaymentScanPage(withRefunds(rows), last == null ? null : new ScanCursor(
                request.by() == ScanOrder.CREATED ? last.payment().createdAt() : last.payment().updatedAt(),
                last.payment().id()).toString());
    }

    public Optional<VerificationPayment> find(UUID paymentId) {
        return withRefunds(jdbc.sql(PAYMENTS + "WHERE payment.id = :id").param("id", paymentId)
                .query(PaymentVerification::toRow).list()).stream().findFirst();
    }

    /** The payments that know one of the postings, as their transfer or through a refund. */
    public List<VerificationPayment> findClaiming(ClaimedPostingsRequest request) {
        return withRefunds(jdbc.sql(PAYMENTS + """
                WHERE payment.ledger_reference_id = ANY(:references)
                   OR payment.ledger_transaction_id = ANY(:transactions)
                   OR payment.id IN (
                       SELECT refund.payment_id FROM refunds refund
                       WHERE refund.ledger_reference_id = ANY(:references)
                          OR refund.ledger_reversal_id = ANY(:transactions))
                ORDER BY payment.created_at, payment.id
                """)
                .param("references", request.referenceId().toArray(UUID[]::new))
                .param("transactions", request.transactionId().toArray(UUID[]::new))
                .query(PaymentVerification::toRow).list());
    }

    public List<VerificationEvent> findEvents(UUID paymentId) {
        return jdbc.sql("""
                SELECT id, event_type, created_at, published_at, attempt_count FROM outbox_events
                WHERE aggregate_type = 'PAYMENT' AND aggregate_id = :id ORDER BY aggregate_sequence
                """).param("id", paymentId)
                .query((row, number) -> new VerificationEvent(row.getObject("id", UUID.class),
                        row.getString("event_type"), instant(row, "created_at"),
                        row.getObject("published_at") == null ? null : instant(row, "published_at"),
                        row.getInt("attempt_count"))).list();
    }

    private List<VerificationPayment> withRefunds(List<Row> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<RefundRow>> refunds = jdbc.sql("""
                SELECT * FROM refunds WHERE payment_id = ANY(:payments) ORDER BY created_at, id
                """)
                .param("payments", rows.stream().map(row -> row.payment().id()).toArray(UUID[]::new))
                .query(PaymentVerification::toRefund).list().stream()
                .collect(Collectors.groupingBy(RefundRow::paymentId, LinkedHashMap::new, Collectors.toList()));
        return rows.stream().map(row -> row.with(refunds.getOrDefault(row.payment().id(), List.of()))).toList();
    }

    private record Row(VerificationPayment payment) {

        VerificationPayment with(List<RefundRow> refunds) {
            Instant updatedAt = refunds.stream().map(RefundRow::updatedAt)
                    .reduce(payment.updatedAt(), (a, b) -> a.isAfter(b) ? a : b);
            return new VerificationPayment(payment.id(), payment.paymentReference(), payment.sourceAccountId(),
                    payment.destinationAccountId(), payment.amount(), payment.currency(), payment.status(),
                    payment.ledgerReferenceId(), payment.ledgerTransactionId(), payment.eventSequence(),
                    payment.createdAt(), updatedAt, refunds.stream().map(RefundRow::refund).toList());
        }
    }

    private record RefundRow(UUID paymentId, Instant updatedAt, Refund refund) {
    }

    private static Row toRow(ResultSet row, int number) throws SQLException {
        return new Row(new VerificationPayment(
                row.getObject("id", UUID.class),
                row.getString("payment_reference"),
                row.getObject("source_account_id", UUID.class),
                row.getObject("destination_account_id", UUID.class),
                row.getBigDecimal("amount"),
                Currency.valueOf(row.getString("currency")),
                PaymentStatus.valueOf(row.getString("status")),
                row.getObject("ledger_reference_id", UUID.class),
                row.getObject("ledger_transaction_id", UUID.class),
                row.getLong("event_sequence"),
                instant(row, "created_at"),
                instant(row, "updated_at"),
                List.of()));
    }

    private static RefundRow toRefund(ResultSet row, int number) throws SQLException {
        return new RefundRow(row.getObject("payment_id", UUID.class), instant(row, "updated_at"), new Refund(
                row.getObject("id", UUID.class),
                row.getString("refund_reference"),
                RefundStatus.valueOf(row.getString("status")),
                row.getBigDecimal("amount"),
                Currency.valueOf(row.getString("currency")),
                row.getObject("ledger_reference_id", UUID.class),
                row.getObject("original_ledger_transaction_id", UUID.class),
                row.getObject("ledger_reversal_id", UUID.class)));
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        return row.getObject(column, OffsetDateTime.class).toInstant();
    }

    private static OffsetDateTime utc(Instant time) {
        return time == null ? null : time.atOffset(ZoneOffset.UTC);
    }
}
