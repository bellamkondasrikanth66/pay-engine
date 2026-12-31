package com.payengine.reconciliation.verification;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import com.payengine.reconciliation.finding.FindingRegister;
import com.payengine.reconciliation.projection.LedgerSnapshot;
import com.payengine.reconciliation.projection.PaymentSnapshot;
import com.payengine.reconciliation.projection.Projections;
import com.payengine.reconciliation.projection.Subject;
import com.payengine.reconciliation.source.LedgerIntegrity;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records judgements. The row of the verified subject is locked first, so that verifications
 * of the same subject take turns, and older evidence never replaces the result of newer evidence.
 */
@Component
class VerificationStore {

    private final JdbcClient jdbc;

    private final Projections projections;

    private final FindingRegister findings;

    private final Clock clock;

    VerificationStore(JdbcClient jdbc, Projections projections, FindingRegister findings, Clock clock) {
        this.jdbc = jdbc;
        this.projections = projections;
        this.findings = findings;
        this.clock = clock;
    }

    /**
     * Records that the local copies fit together. That is not enough to end a finding.
     *
     * @param requested what was to be verified: the judged payment, or one of its transactions
     * @return false if there is an open finding, in which case nothing is recorded
     */
    @Transactional
    public boolean recordConsistentCopies(Subject requested, Judgement judgement) {
        List<Subject> subjects = subjects(requested, judgement);
        for (Subject subject : subjects) {
            jdbc.sql("SELECT 1 FROM %s WHERE %s = :id FOR UPDATE".formatted(table(subject), key(subject)))
                    .param("id", subject.id()).query(Integer.class).optional();
        }
        if (subjects.stream().anyMatch(findings::hasOpen)) {
            return false;
        }
        for (Subject subject : subjects) {
            jdbc.sql("UPDATE %s SET outcome = :outcome, verified_at = :now WHERE %s = :id"
                            .formatted(table(subject), key(subject)))
                    .param("outcome", judgement.outcome().name())
                    .param("now", utc(clock.instant()))
                    .param("id", subject.id())
                    .update();
        }
        return true;
    }

    /** Records what the services answered. */
    @Transactional
    public void record(Subject requested, Judgement judgement, List<PaymentSnapshot> payments,
            List<LedgerSnapshot> transactions, Instant evidenceAt) {
        payments.forEach(projections::save);
        transactions.forEach(projections::save);
        for (Subject subject : subjects(requested, judgement)) {
            if (isLatest(subject, judgement.outcome(), evidenceAt)) {
                findings.update(subject.equals(judgement.subject()) ? judgement : judgement.appliedTo(subject),
                        evidenceAt);
            }
        }
    }

    /** Records what the ledger says about itself. */
    @Transactional
    public void record(Judgement judgement, LedgerIntegrity integrity, Instant evidenceAt) {
        int updated = jdbc.sql("""
                INSERT INTO ledger_integrity AS stored (evidence_at, consistent, accounts_checked,
                    transactions_checked, system_funding, customer_liabilities, currency)
                VALUES (:evidenceAt, :consistent, :accounts, :transactions, :funding, :liabilities, :currency)
                ON CONFLICT (id, workspace_id) DO UPDATE
                SET evidence_at = excluded.evidence_at, consistent = excluded.consistent,
                    accounts_checked = excluded.accounts_checked,
                    transactions_checked = excluded.transactions_checked, system_funding = excluded.system_funding,
                    customer_liabilities = excluded.customer_liabilities, currency = excluded.currency
                WHERE stored.evidence_at <= excluded.evidence_at
                """)
                .param("evidenceAt", utc(evidenceAt))
                .param("consistent", judgement.confirmed().isEmpty())
                .param("accounts", integrity.accountsChecked())
                .param("transactions", integrity.transactionsChecked())
                .param("funding", integrity.systemFunding())
                .param("liabilities", integrity.customerLiabilities())
                .param("currency", integrity.currency())
                .update();
        // A list that was cut off cannot prove that an earlier finding is gone.
        if (updated == 1) {
            findings.update(judgement, evidenceAt, !integrity.truncated());
        }
    }

    private boolean isLatest(Subject subject, Outcome outcome, Instant evidenceAt) {
        return jdbc.sql("""
                UPDATE %s SET outcome = :outcome, verified_at = :now, evidence_at = :evidenceAt
                WHERE %s = :id AND (evidence_at IS NULL OR evidence_at <= :evidenceAt)
                """.formatted(table(subject), key(subject)))
                .param("outcome", outcome.name())
                .param("now", utc(clock.instant()))
                .param("evidenceAt", utc(evidenceAt))
                .param("id", subject.id())
                .update() == 1;
    }

    /** Payments always come first, so that two transactions cannot wait for each other. */
    private static List<Subject> subjects(Subject requested, Judgement judgement) {
        return judgement.subject().equals(requested) ? List.of(requested) : List.of(judgement.subject(), requested);
    }

    private static String table(Subject subject) {
        return subject.type() == Subject.Type.PAYMENT ? "payment_snapshots" : "ledger_snapshots";
    }

    private static String key(Subject subject) {
        return subject.type() == Subject.Type.PAYMENT ? "payment_id" : "transaction_id";
    }

    private static OffsetDateTime utc(Instant time) {
        return time.atOffset(ZoneOffset.UTC);
    }
}
