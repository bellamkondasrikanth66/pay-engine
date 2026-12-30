package com.payengine.fraud.assessment;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Makes assessments of one account take turns, across all instances of this service. */
@Repository
class AccountLocks {

    private final JdbcClient jdbc;

    private final Clock clock;

    AccountLocks(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * Waits until no other transaction holds the account, and keeps it until the caller's
     * transaction ends. Statements after this one see everything the previous holder stored.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(UUID accountId) {
        jdbc.sql("INSERT INTO account_locks (account_id, created_at) VALUES (:id, :now) ON CONFLICT DO NOTHING")
                .param("id", accountId)
                .param("now", clock.instant().atOffset(ZoneOffset.UTC))
                .update();
        jdbc.sql("SELECT account_id FROM account_locks WHERE account_id = :id FOR UPDATE")
                .param("id", accountId)
                .query(UUID.class)
                .single();
    }
}
