package com.payengine.ledger.account;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import com.payengine.workspace.WorkspaceInitializer;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Gives every new workspace a funding account of its own, so that its money can be accounted for
 * without looking at any other workspace. The one for development was created by a migration.
 */
@Component
class FundingAccountInitializer implements WorkspaceInitializer {

    private final JdbcClient jdbc;

    FundingAccountInitializer(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void initialize() {
        UUID id = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        jdbc.sql("""
                INSERT INTO ledger_accounts (id, account_code, account_type, normal_balance, currency, created_at)
                VALUES (:id, :code, 'SYSTEM_FUNDING', 'DEBIT', 'USD', :now)
                """)
                .param("id", id).param("code", LedgerAccountService.SYSTEM_FUNDING_CODE).param("now", now).update();
        jdbc.sql("""
                INSERT INTO account_balances (ledger_account_id, balance, currency, version, updated_at)
                VALUES (:id, 0.00, 'USD', 0, :now)
                """)
                .param("id", id).param("now", now).update();
    }
}
