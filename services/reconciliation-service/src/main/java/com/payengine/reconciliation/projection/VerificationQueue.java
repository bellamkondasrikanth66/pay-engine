package com.payengine.reconciliation.projection;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import com.payengine.reconciliation.projection.Subject.Type;
import com.payengine.workspace.WorkspaceContext;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Subjects that changed and are to be verified once they had time to settle. */
@Repository
public class VerificationQueue {

    private final JdbcClient jdbc;

    private final Clock clock;

    VerificationQueue(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Adds the subject. If it is already waiting, the later change decides when it is due. */
    public void add(Subject subject, Instant dueAt) {
        jdbc.sql("""
                INSERT INTO verification_queue AS waiting (subject_type, subject_id, due_at, attempts, ticket)
                VALUES (:type, :id, :dueAt, 0, gen_random_uuid())
                ON CONFLICT (subject_type, subject_id) DO UPDATE
                SET due_at = GREATEST(waiting.due_at, excluded.due_at), attempts = 0, ticket = excluded.ticket
                """)
                .param("type", subject.type().name())
                .param("id", subject.id())
                .param("dueAt", utc(dueAt))
                .update();
    }

    /**
     * Takes the subject that has been due for the longest time. It becomes due again after the
     * given time, unless it is removed before, so nothing is lost if the worker stops. Looks in all
     * workspaces.
     */
    public Optional<Claim> claimNext(Duration time) {
        Instant now = clock.instant();
        return WorkspaceContext.acrossAll(() -> jdbc.sql("""
                UPDATE verification_queue
                SET due_at = :dueAgain, attempts = attempts + 1, ticket = gen_random_uuid()
                WHERE (subject_type, subject_id) = (
                    SELECT subject_type, subject_id FROM verification_queue
                    WHERE due_at <= :now
                    ORDER BY due_at, subject_id
                    LIMIT 1
                    FOR UPDATE SKIP LOCKED)
                RETURNING subject_type, subject_id, workspace_id, attempts, ticket
                """)
                .param("now", utc(now))
                .param("dueAgain", utc(now.plus(time)))
                .query((row, number) -> new Claim(
                        new Subject(Type.valueOf(row.getString("subject_type")),
                                row.getObject("subject_id", UUID.class)),
                        row.getObject("workspace_id", UUID.class), row.getInt("attempts"),
                        row.getObject("ticket", UUID.class)))
                .optional());
    }

    /** Has no effect if the subject changed again after it was claimed. */
    public void remove(Claim claim) {
        jdbc.sql("DELETE FROM verification_queue WHERE subject_type = :type AND subject_id = :id AND ticket = :ticket")
                .param("type", claim.subject().type().name())
                .param("id", claim.subject().id())
                .param("ticket", claim.ticket())
                .update();
    }

    /** Has no effect if the subject changed again after it was claimed. */
    public void postpone(Claim claim, Instant dueAt) {
        jdbc.sql("""
                UPDATE verification_queue SET due_at = :dueAt
                WHERE subject_type = :type AND subject_id = :id AND ticket = :ticket
                """)
                .param("dueAt", utc(dueAt))
                .param("type", claim.subject().type().name())
                .param("id", claim.subject().id())
                .param("ticket", claim.ticket())
                .update();
    }

    private static OffsetDateTime utc(Instant time) {
        return time.atOffset(ZoneOffset.UTC);
    }

    public record Claim(Subject subject, UUID workspaceId, int attempts, UUID ticket) {
    }
}
