package com.payengine.reconciliation.projection;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The local copies of payments and ledger transactions. Events and scans arrive in any order,
 * so an older version never replaces a newer one. Both carry the same event sequence number.
 * With equal numbers, a service's own answer replaces an event but never the other way round,
 * and the time of the change decides between two answers.
 */
@Repository
public class Projections implements EvidenceSource {

    private static final String PAYMENTS = "SELECT * FROM payment_snapshots payment ";

    private static final String TRANSACTIONS = "SELECT * FROM ledger_snapshots posting ";

    private static final String UNLESS_OLDER = """
            WHERE excluded.event_sequence > stored.event_sequence
               OR excluded.event_sequence = stored.event_sequence AND NOT excluded.from_event
                  AND (stored.from_event OR excluded.source_updated_at >= stored.source_updated_at)
            """;

    private final JdbcClient jdbc;

    private final Clock clock;

    Projections(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Stores what an event says. A field that is null was not part of it and is kept. */
    public void saveFromEvent(PaymentSnapshot payment) {
        save(payment, true);
    }

    /** Stores what the payment service answered. */
    public void save(PaymentSnapshot payment) {
        save(payment, false);
    }

    private void save(PaymentSnapshot payment, boolean fromEvent) {
        jdbc.sql("""
                INSERT INTO payment_snapshots AS stored (payment_id, payment_reference, source_account_id,
                    destination_account_id, amount, currency, status, ledger_reference_id, ledger_transaction_id,
                    event_sequence, from_event, source_created_at, source_updated_at, projected_at)
                VALUES (:id, :paymentReference, :source, :destination, :amount, :currency, :status, :ledgerReference,
                    :ledgerTransaction, :sequence, :fromEvent, :createdAt, :updatedAt, :now)
                ON CONFLICT (payment_id) DO UPDATE
                SET payment_reference = excluded.payment_reference,
                    source_account_id = excluded.source_account_id,
                    destination_account_id = excluded.destination_account_id,
                    amount = excluded.amount, currency = excluded.currency, status = excluded.status,
                    ledger_reference_id = CASE WHEN excluded.from_event
                        THEN COALESCE(excluded.ledger_reference_id, stored.ledger_reference_id)
                        ELSE excluded.ledger_reference_id END,
                    ledger_transaction_id = CASE WHEN excluded.from_event
                        THEN COALESCE(excluded.ledger_transaction_id, stored.ledger_transaction_id)
                        ELSE excluded.ledger_transaction_id END,
                    event_sequence = excluded.event_sequence, from_event = excluded.from_event,
                    source_created_at = COALESCE(excluded.source_created_at, stored.source_created_at),
                    source_updated_at = excluded.source_updated_at, projected_at = excluded.projected_at
                """ + UNLESS_OLDER)
                .param("id", payment.id())
                .param("paymentReference", payment.paymentReference())
                .param("source", payment.sourceAccountId())
                .param("destination", payment.destinationAccountId())
                .param("amount", payment.amount())
                .param("currency", payment.currency())
                .param("status", payment.status().name())
                .param("ledgerReference", payment.ledgerReferenceId(), Types.OTHER)
                .param("ledgerTransaction", payment.ledgerTransactionId(), Types.OTHER)
                .param("sequence", payment.eventSequence())
                .param("fromEvent", fromEvent)
                .param("createdAt", utc(payment.createdAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("updatedAt", utc(payment.updatedAt()))
                .param("now", now())
                .update();
        payment.refunds().forEach(refund -> save(refund, payment, fromEvent));
    }

    private void save(RefundSnapshot refund, PaymentSnapshot payment, boolean fromEvent) {
        jdbc.sql("""
                INSERT INTO refund_snapshots AS stored (refund_id, payment_id, refund_reference, status, amount,
                    currency, ledger_reference_id, original_ledger_transaction_id, ledger_reversal_id,
                    event_sequence, from_event, source_updated_at, projected_at)
                VALUES (:id, :payment, :refundReference, :status, :amount, :currency, :ledgerReference, :original,
                    :reversal, :sequence, :fromEvent, :updatedAt, :now)
                ON CONFLICT (refund_id) DO UPDATE
                SET status = excluded.status, amount = excluded.amount, currency = excluded.currency,
                    ledger_reference_id = CASE WHEN excluded.from_event
                        THEN COALESCE(excluded.ledger_reference_id, stored.ledger_reference_id)
                        ELSE excluded.ledger_reference_id END,
                    original_ledger_transaction_id = COALESCE(excluded.original_ledger_transaction_id,
                        stored.original_ledger_transaction_id),
                    ledger_reversal_id = CASE WHEN excluded.from_event
                        THEN COALESCE(excluded.ledger_reversal_id, stored.ledger_reversal_id)
                        ELSE excluded.ledger_reversal_id END,
                    event_sequence = excluded.event_sequence, from_event = excluded.from_event,
                    source_updated_at = excluded.source_updated_at,
                    projected_at = excluded.projected_at
                """ + UNLESS_OLDER)
                .param("id", refund.id())
                .param("payment", payment.id())
                .param("refundReference", refund.refundReference())
                .param("status", refund.status().name())
                .param("amount", refund.amount())
                .param("currency", refund.currency())
                .param("ledgerReference", refund.ledgerReferenceId(), Types.OTHER)
                .param("original", refund.originalLedgerTransactionId(), Types.OTHER)
                .param("reversal", refund.ledgerReversalId(), Types.OTHER)
                .param("sequence", payment.eventSequence())
                .param("fromEvent", fromEvent)
                .param("updatedAt", utc(payment.updatedAt()))
                .param("now", now())
                .update();
    }

    /**
     * Stores a new transaction. Transactions never change, and an event can only add its ID to
     * one that is already known.
     */
    public void saveFromEvent(LedgerSnapshot transaction, UUID eventId) {
        save(transaction, eventId, "event_id = excluded.event_id");
    }

    /** Stores what the ledger answered, which replaces what an event said. */
    public void save(LedgerSnapshot transaction) {
        save(transaction, null, """
                reference_id = excluded.reference_id, transaction_type = excluded.transaction_type,
                debited_account_id = excluded.debited_account_id, credited_account_id = excluded.credited_account_id,
                amount = excluded.amount, currency = excluded.currency, reversal_of = excluded.reversal_of,
                posted_at = excluded.posted_at, projected_at = excluded.projected_at
                """);
    }

    private void save(LedgerSnapshot transaction, UUID eventId, String change) {
        jdbc.sql("""
                INSERT INTO ledger_snapshots (transaction_id, reference_id, transaction_type, debited_account_id,
                    credited_account_id, amount, currency, reversal_of, posted_at, event_id, projected_at)
                VALUES (:id, :reference, :type, :debited, :credited, :amount, :currency, :reversalOf, :postedAt,
                    :event, :now)
                ON CONFLICT (transaction_id) DO UPDATE SET\s""" + change)
                .param("id", transaction.id())
                .param("reference", transaction.referenceId())
                .param("type", transaction.type().name())
                .param("debited", transaction.debitedAccountId(), Types.OTHER)
                .param("credited", transaction.creditedAccountId(), Types.OTHER)
                .param("amount", transaction.amount())
                .param("currency", transaction.currency())
                .param("reversalOf", transaction.reversalOf(), Types.OTHER)
                .param("postedAt", utc(transaction.createdAt()))
                .param("event", eventId, Types.OTHER)
                .param("now", now())
                .update();
    }

    /** Remembers which run the payment service returned them to. */
    public void markPaymentsScanned(UUID run, Collection<UUID> payments) {
        jdbc.sql("UPDATE payment_snapshots SET scanned_by_run = :run WHERE payment_id = ANY(:payments)")
                .param("run", run).param("payments", payments.toArray(UUID[]::new)).update();
    }

    /** Remembers which run the ledger returned them to. */
    public void markTransactionsScanned(UUID run, Collection<UUID> transactions) {
        jdbc.sql("UPDATE ledger_snapshots SET scanned_by_run = :run WHERE transaction_id = ANY(:transactions)")
                .param("run", run).param("transactions", transactions.toArray(UUID[]::new)).update();
    }

    @Override
    public Optional<PaymentSnapshot> findPayment(UUID id) {
        return withRefunds(jdbc.sql(PAYMENTS + "WHERE payment.payment_id = :id").param("id", id)
                .query(Projections::toPayment).list()).stream().findFirst();
    }

    public Optional<LedgerSnapshot> findTransaction(UUID id) {
        return jdbc.sql(TRANSACTIONS + "WHERE posting.transaction_id = :id").param("id", id)
                .query(Projections::toTransaction).optional();
    }

    @Override
    public List<PaymentSnapshot> findClaiming(Collection<UUID> references, Collection<UUID> transactions) {
        return withRefunds(jdbc.sql(PAYMENTS + """
                WHERE payment.ledger_reference_id = ANY(:references)
                   OR payment.ledger_transaction_id = ANY(:transactions)
                   OR payment.payment_id IN (
                       SELECT refund.payment_id FROM refund_snapshots refund
                       WHERE refund.ledger_reference_id = ANY(:references)
                          OR refund.ledger_reversal_id = ANY(:transactions))
                ORDER BY payment.payment_id
                """)
                .param("references", references.toArray(UUID[]::new))
                .param("transactions", transactions.toArray(UUID[]::new))
                .query(Projections::toPayment).list());
    }

    @Override
    public List<LedgerSnapshot> findRelated(Collection<UUID> references, Collection<UUID> transactions) {
        return jdbc.sql("""
                WITH direct AS (
                    SELECT transaction_id FROM ledger_snapshots
                    WHERE reference_id = ANY(:references) OR transaction_id = ANY(:transactions)
                )
                """ + TRANSACTIONS + """
                WHERE posting.transaction_id IN (SELECT transaction_id FROM direct)
                   OR posting.reversal_of IN (SELECT transaction_id FROM direct)
                   OR posting.reversal_of = ANY(:transactions)
                ORDER BY posting.posted_at, posting.transaction_id
                """)
                .param("references", references.toArray(UUID[]::new))
                .param("transactions", transactions.toArray(UUID[]::new))
                .query(Projections::toTransaction).list();
    }

    private List<PaymentSnapshot> withRefunds(List<PaymentSnapshot> payments) {
        if (payments.isEmpty()) {
            return payments;
        }
        Map<UUID, List<RefundSnapshot>> refunds = new LinkedHashMap<>();
        jdbc.sql("SELECT * FROM refund_snapshots WHERE payment_id = ANY(:payments) ORDER BY refund_id")
                .param("payments", payments.stream().map(PaymentSnapshot::id).toArray(UUID[]::new))
                .query(row -> {
                    refunds.computeIfAbsent(row.getObject("payment_id", UUID.class), id -> new ArrayList<>())
                            .add(toRefund(row));
                });
        return payments.stream().map(payment -> new PaymentSnapshot(payment.id(), payment.paymentReference(),
                payment.sourceAccountId(), payment.destinationAccountId(), payment.amount(), payment.currency(),
                payment.status(), payment.ledgerReferenceId(), payment.ledgerTransactionId(),
                payment.eventSequence(), payment.createdAt(), payment.updatedAt(),
                refunds.getOrDefault(payment.id(), List.of()))).toList();
    }

    private static PaymentSnapshot toPayment(ResultSet row, int number) throws SQLException {
        return new PaymentSnapshot(
                row.getObject("payment_id", UUID.class),
                row.getString("payment_reference"),
                row.getObject("source_account_id", UUID.class),
                row.getObject("destination_account_id", UUID.class),
                row.getBigDecimal("amount"),
                row.getString("currency"),
                PaymentStatus.valueOf(row.getString("status")),
                row.getObject("ledger_reference_id", UUID.class),
                row.getObject("ledger_transaction_id", UUID.class),
                row.getLong("event_sequence"),
                instant(row, "source_created_at"),
                instant(row, "source_updated_at"),
                List.of());
    }

    private static RefundSnapshot toRefund(ResultSet row) throws SQLException {
        return new RefundSnapshot(
                row.getObject("refund_id", UUID.class),
                row.getString("refund_reference"),
                RefundStatus.valueOf(row.getString("status")),
                row.getBigDecimal("amount"),
                row.getString("currency"),
                row.getObject("ledger_reference_id", UUID.class),
                row.getObject("original_ledger_transaction_id", UUID.class),
                row.getObject("ledger_reversal_id", UUID.class));
    }

    private static LedgerSnapshot toTransaction(ResultSet row, int number) throws SQLException {
        return new LedgerSnapshot(
                row.getObject("transaction_id", UUID.class),
                row.getObject("reference_id", UUID.class),
                TransactionType.valueOf(row.getString("transaction_type")),
                row.getBigDecimal("amount"),
                row.getString("currency"),
                row.getObject("reversal_of", UUID.class),
                row.getObject("debited_account_id", UUID.class),
                row.getObject("credited_account_id", UUID.class),
                instant(row, "posted_at"));
    }

    private OffsetDateTime now() {
        return utc(clock.instant());
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        OffsetDateTime time = row.getObject(column, OffsetDateTime.class);
        return time == null ? null : time.toInstant();
    }

    private static OffsetDateTime utc(Instant time) {
        return time == null ? null : time.atOffset(ZoneOffset.UTC);
    }
}
