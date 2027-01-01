package com.payengine.account.wallet;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

import com.payengine.account.correlation.CorrelationId;
import com.payengine.workspace.WorkspaceContext;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Remembers which new accounts still need a wallet. Except for {@link #add}, each method is one
 * short statement with its own transaction, so no lock is held while the ledger service is called.
 */
@Component
public class WalletRequests {

    private final JdbcClient jdbc;

    private final Duration leaseDuration;

    WalletRequests(JdbcClient jdbc, WalletProvisioningProperties provisioning) {
        this.jdbc = jdbc;
        this.leaseDuration = provisioning.leaseDuration();
    }

    /** Has to be a part of the transaction that creates the account. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void add(UUID accountId) {
        OffsetDateTime now = utc(Instant.now());
        jdbc.sql("""
                INSERT INTO wallet_requests (account_id, correlation_id, attempt_count, requested_at, next_attempt_at)
                VALUES (:accountId, :correlationId, 0, :now, :now)
                """)
                .param("accountId", accountId)
                .param("correlationId", CorrelationId.current())
                .param("now", now)
                .update();
    }

    /**
     * Takes the request that has been due for the longest time. If this instance stops before it
     * reports a result, the request is due again when the lease ends. Looks in all workspaces.
     */
    Optional<WalletRequest> claimNext() {
        Instant now = Instant.now();
        return WorkspaceContext.acrossAll(() -> jdbc.sql("""
                UPDATE wallet_requests
                SET attempt_count = attempt_count + 1, next_attempt_at = :leaseEnd
                WHERE account_id = (
                    SELECT account_id FROM wallet_requests
                    WHERE completed_at IS NULL AND next_attempt_at <= :now
                    ORDER BY next_attempt_at
                    LIMIT 1
                    FOR UPDATE SKIP LOCKED)
                RETURNING account_id, workspace_id, attempt_count, correlation_id
                """)
                .param("leaseEnd", utc(now.plus(leaseDuration)))
                .param("now", utc(now))
                .query((row, number) -> new WalletRequest(row.getObject("account_id", UUID.class),
                        row.getObject("workspace_id", UUID.class), row.getInt("attempt_count"),
                        row.getString("correlation_id")))
                .optional());
    }

    /** A wallet that exists is a fact, so it does not matter which attempt found out. */
    void complete(WalletRequest request) {
        jdbc.sql("""
                UPDATE wallet_requests
                SET completed_at = :now, next_attempt_at = NULL, last_error = NULL
                WHERE account_id = :accountId AND completed_at IS NULL
                """)
                .param("now", utc(Instant.now()))
                .param("accountId", request.accountId())
                .update();
    }

    /** Changes nothing if the lease ran out and another attempt has begun since. */
    void retryAfter(WalletRequest request, Duration delay, String error) {
        jdbc.sql("""
                UPDATE wallet_requests
                SET next_attempt_at = :nextAttempt, last_error = :error
                WHERE account_id = :accountId AND attempt_count = :attempt AND completed_at IS NULL
                """)
                .param("nextAttempt", utc(Instant.now().plus(delay)))
                .param("error", error)
                .param("accountId", request.accountId())
                .param("attempt", request.attempt())
                .update();
    }

    /** Looks in all workspaces, and only at the small index of the requests that are not completed. */
    Backlog backlog() {
        return WorkspaceContext.acrossAll(() -> jdbc.sql("""
                SELECT count(*) AS pending, min(requested_at) AS oldest FROM wallet_requests
                WHERE completed_at IS NULL
                """).query((row, number) -> {
                    OffsetDateTime oldest = row.getObject("oldest", OffsetDateTime.class);
                    return new Backlog(row.getInt("pending"), oldest == null ? Duration.ZERO
                            : Duration.between(oldest.toInstant(), Instant.now()));
                }).single());
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }

    record Backlog(int pending, Duration oldestAge) {
    }
}
