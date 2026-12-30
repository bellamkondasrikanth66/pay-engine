package com.payengine.reconciliation.investigation;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.payengine.reconciliation.correlation.CorrelationId;
import com.payengine.reconciliation.operation.OperatorCommand;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Everything that ever happened to a case. The database refuses to change or delete entries. */
@Repository
class CaseHistory {

    private final JdbcClient jdbc;

    CaseHistory(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Call it after the case was stored, in the same transaction.
     *
     * @param command null if evidence and not an operator caused the entry
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void add(InvestigationCase subject, CaseStatus previousStatus, EntryType type, OperatorCommand command,
            String detail, Instant now) {
        jdbc.sql("""
                INSERT INTO case_history (case_id, entry_type, previous_status, new_status, operator, action_id,
                    detail, correlation_id, occurred_at)
                VALUES (:case, :type, :previous, :new, :operator, CAST(:action AS uuid), :detail, :correlationId,
                    :now)
                """)
                .param("case", subject.getId())
                .param("type", type.name())
                .param("previous", previousStatus == null ? null : previousStatus.name())
                .param("new", subject.getStatus().name())
                .param("operator", command == null ? null : command.operator())
                .param("action", command == null ? null : command.actionId())
                .param("detail", detail)
                .param("correlationId", CorrelationId.current())
                .param("now", now.atOffset(ZoneOffset.UTC))
                .update();
    }

    List<CaseHistoryEntry> findAll(UUID caseId) {
        return jdbc.sql("SELECT * FROM case_history WHERE case_id = :case ORDER BY recorded_order")
                .param("case", caseId)
                .query((row, number) -> {
                    String previous = row.getString("previous_status");
                    return new CaseHistoryEntry(EntryType.valueOf(row.getString("entry_type")),
                            previous == null ? null : CaseStatus.valueOf(previous),
                            CaseStatus.valueOf(row.getString("new_status")), row.getString("operator"),
                            row.getObject("action_id", UUID.class), row.getString("detail"),
                            row.getObject("occurred_at", OffsetDateTime.class).toInstant());
                }).list();
    }
}
