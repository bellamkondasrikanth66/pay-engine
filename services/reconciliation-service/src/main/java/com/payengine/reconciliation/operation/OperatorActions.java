package com.payengine.reconciliation.operation;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import com.payengine.reconciliation.correlation.CorrelationId;
import com.payengine.reconciliation.exception.ErrorCode;
import com.payengine.reconciliation.exception.ReconciliationException;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Carries out each operator action at most once and records it permanently, in the same
 * transaction as its effect. Refused actions are recorded as well.
 */
@Component
@Transactional(propagation = Propagation.NEVER)
public class OperatorActions {

    /** Tells whether the answer belongs to an earlier, identical request. */
    public static final String REPLAYED_HEADER = "Idempotent-Replayed";

    private static final Logger log = LoggerFactory.getLogger(OperatorActions.class);

    private final JdbcClient jdbc;

    private final TransactionTemplate transaction;

    private final MeterRegistry metrics;

    private final Clock clock;

    OperatorActions(JdbcClient jdbc, PlatformTransactionManager transactionManager, MeterRegistry metrics,
            Clock clock) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactionManager);
        this.metrics = metrics;
        this.clock = clock;
    }

    /** What an action did, or why it did nothing. */
    public record Result(UUID targetId, ErrorCode refusal, String detail) {

        public static Result accepted(UUID targetId) {
            return new Result(targetId, null, null);
        }

        public static Result refused(ErrorCode refusal, String detail) {
            return new Result(null, refusal, detail);
        }
    }

    /** @param replayed whether an identical request had already been carried out */
    public record Recorded(UUID targetId, boolean replayed) {
    }

    private record Stored(OperatorCommand command, UUID targetId, ErrorCode refusal) {
    }

    /** The action with this ID, for example to avoid slow work that was already done. */
    public Optional<Recorded> findEarlier(OperatorCommand command) {
        return find(command.actionId()).map(stored -> replay(stored, command));
    }

    /**
     * @param effect must not change anything if it refuses
     * @throws ReconciliationException if the action is refused, after that was recorded
     */
    public Recorded perform(OperatorCommand command, Supplier<Result> effect) {
        Recorded recorded;
        Result[] result = new Result[1];
        recorded = transaction.execute(status -> {
            // The same request may arrive twice at once. The second one waits here.
            jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:id, 0))")
                    .param("id", command.actionId().toString()).query((row, number) -> 0).single();
            Optional<Stored> earlier = find(command.actionId());
            if (earlier.isPresent()) {
                return replay(earlier.get(), command);
            }
            result[0] = effect.get();
            store(command, result[0]);
            return new Recorded(result[0].targetId(), false);
        });
        if (result[0] != null) {
            ErrorCode refusal = result[0].refusal();
            String outcome = refusal == null ? "ACCEPTED" : "REFUSED";
            metrics.counter("payengine.operator.actions", "type", command.type().name(), "outcome", outcome)
                    .increment();
            log.atInfo().addKeyValue("actionId", command.actionId()).addKeyValue("operator", command.operator())
                    .addKeyValue("type", command.type()).addKeyValue("outcome", outcome)
                    .addKeyValue("refusalCode", refusal).log("Operator action recorded");
            if (refusal != null) {
                throw new ReconciliationException(refusal, result[0].detail());
            }
        }
        return recorded;
    }

    private static Recorded replay(Stored stored, OperatorCommand command) {
        if (!stored.command().equals(command)) {
            throw new ReconciliationException(ErrorCode.OPERATOR_ACTION_CONFLICT,
                    "This action ID was already used for a different request.");
        }
        if (stored.refusal() != null) {
            throw new ReconciliationException(stored.refusal(), "This action was already refused.");
        }
        return new Recorded(stored.targetId(), true);
    }

    private Optional<Stored> find(UUID actionId) {
        return jdbc.sql("SELECT * FROM operator_actions WHERE action_id = :id").param("id", actionId)
                .query((row, number) -> {
                    OperatorCommand.Type type = OperatorCommand.Type.valueOf(row.getString("action_type"));
                    UUID target = row.getObject("target_id", UUID.class);
                    String refusal = row.getString("refusal_code");
                    return new Stored(new OperatorCommand(actionId, type,
                            type == OperatorCommand.Type.START_RUN ? null : target, row.getString("parameters"),
                            row.getString("operator"), row.getString("reason")), target,
                            refusal == null ? null : ErrorCode.valueOf(refusal));
                }).optional();
    }

    private void store(OperatorCommand command, Result result) {
        jdbc.sql("""
                INSERT INTO operator_actions (action_id, action_type, target_id, parameters, operator, reason,
                    outcome, refusal_code, correlation_id, occurred_at)
                VALUES (:id, :type, CAST(:target AS uuid), :parameters, :operator, :reason, :outcome, :refusal,
                    :correlationId, :now)
                """)
                .param("id", command.actionId())
                .param("type", command.type().name())
                .param("target", result.targetId() == null ? command.targetId() : result.targetId())
                .param("parameters", command.parameters())
                .param("operator", command.operator())
                .param("reason", command.reason())
                .param("outcome", result.refusal() == null ? "ACCEPTED" : "REFUSED")
                .param("refusal", result.refusal() == null ? null : result.refusal().name())
                .param("correlationId", CorrelationId.current())
                .param("now", clock.instant().atOffset(ZoneOffset.UTC))
                .update();
    }
}
