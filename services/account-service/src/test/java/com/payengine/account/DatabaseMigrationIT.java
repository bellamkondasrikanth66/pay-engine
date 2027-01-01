package com.payengine.account;

import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@IntegrationTest
class DatabaseMigrationIT {

    @Autowired
    private Flyway flyway;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void appliesEveryMigrationToCleanDatabase() {
        assertThat(flyway.info().pending()).isEmpty();
        assertThat(flyway.info().applied()).extracting(migration -> migration.getVersion().getVersion())
                .containsExactly("1", "2", "3", "4", "5", "6", "7");
        assertThat(flyway.validateWithResult().validationSuccessful).isTrue();
    }

    @Test
    void keepsFinancialDataOutOfAccounts() {
        assertThat(jdbc.queryForList(
                "SELECT column_name FROM information_schema.columns WHERE table_name = 'accounts'", String.class))
                .containsExactlyInAnyOrder("id", "workspace_id", "account_number", "customer_id", "account_type",
                        "currency", "status", "created_at", "updated_at", "version");
    }

    @ParameterizedTest
    @CsvSource({
            "BUSINESS, USD, ACTIVE, PE000000000001, ck_accounts_account_type",
            "CHECKING, EUR, ACTIVE, PE000000000001, ck_accounts_currency",
            "CHECKING, USD, CLOSED, PE000000000001, ck_accounts_status",
            "CHECKING, USD, ACTIVE, 1234, ck_accounts_account_number",
            "CHECKING, USD, ACTIVE, PE000000000001, fk_accounts_customer"
    })
    void rejectsInvalidAccounts(String type, String currency, String status, String number, String constraint) {
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO accounts (id, account_number, customer_id, account_type, currency, status,
                                      created_at, updated_at, version)
                VALUES (?, ?, ?, ?, ?, ?, now(), now(), 0)
                """, UUID.randomUUID(), number, UUID.randomUUID(), type, currency, status))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(constraint);
    }

    @Test
    void walletRequestsHoldNoFinancialData() {
        assertThat(jdbc.queryForList(
                "SELECT column_name FROM information_schema.columns WHERE table_name = 'wallet_requests'", String.class))
                .containsExactlyInAnyOrder("account_id", "workspace_id", "correlation_id", "attempt_count", "requested_at",
                        "next_attempt_at", "completed_at", "last_error");
    }

    @Test
    void rejectsEmailThatIsNotNormalized() {
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO customers (id, first_name, last_name, email, created_at, updated_at, version)
                VALUES (?, 'Ada', 'Lopez', 'Ada@Example.com', now(), now(), 0)
                """, UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_customers_email_normalized");
    }
}
