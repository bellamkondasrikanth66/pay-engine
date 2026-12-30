package com.payengine.account.account;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import com.payengine.account.IntegrationTest;
import com.payengine.account.customer.Customer;
import com.payengine.account.customer.CustomerRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@IntegrationTest
class AccountStatusIT {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private CustomerRepository customers;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private UUID accountId;

    @BeforeEach
    void openAccount() {
        Customer customer = customers.save(
                new Customer("John", "Smith", "status." + UUID.randomUUID() + "@example.com"));
        accountId = accounts.save(new Account("PE%012d".formatted(Math.abs(UUID.randomUUID().hashCode())),
                customer.getId(), AccountType.CHECKING, Currency.USD)).getId();
    }

    @Test
    void freezesAndReactivatesAccount() throws Exception {
        changeStatus("FROZEN").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("FROZEN"));
        assertThat(stored().getStatus()).isEqualTo(AccountStatus.FROZEN);
        assertThat(stored().getUpdatedAt()).isAfter(stored().getCreatedAt());

        changeStatus("ACTIVE").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"));
        assertThat(stored().getStatus()).isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    void repeatingTheCurrentStatusWritesNothing() throws Exception {
        changeStatus("FROZEN").andExpect(status().isOk());
        String before = rowVersion();

        changeStatus("FROZEN").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("FROZEN"));

        assertThat(rowVersion()).isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"status\": \"CLOSED\"}", "{\"status\": null}", "{}"})
    void rejectsInvalidStatus(String body) throws Exception {
        send(accountId, body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("status"));
    }

    @Test
    void reportsUnknownAccount() throws Exception {
        send(UUID.randomUUID(), "{\"status\": \"FROZEN\"}")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ACCOUNT_NOT_FOUND"));
    }

    /**
     * Holds an uncommitted change to the account while the request reads the old version
     * and waits for the row, so the two updates always overlap.
     */
    @Test
    void rejectsUpdateThatOverlapsAnotherOne() throws Exception {
        CompletableFuture<MockHttpServletResponse> request =
                new TransactionTemplate(transactionManager).execute(transaction -> {
                    jdbc.update("UPDATE accounts SET version = version + 1 WHERE id = ?", accountId);
                    CompletableFuture<MockHttpServletResponse> pending = CompletableFuture.supplyAsync(this::freeze);
                    await().atMost(Duration.ofSeconds(10)).until(this::someUpdateIsWaitingForLock);
                    return pending;
                });

        MockHttpServletResponse response = request.get(10, TimeUnit.SECONDS);

        assertThat(response.getStatus()).isEqualTo(409);
        assertThat(response.getContentAsString()).contains("CONCURRENT_MODIFICATION");
        assertThat(stored().getStatus()).isEqualTo(AccountStatus.ACTIVE);
    }

    private MockHttpServletResponse freeze() {
        try {
            return changeStatus("FROZEN").andReturn().getResponse();
        }
        catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private boolean someUpdateIsWaitingForLock() {
        return jdbc.queryForObject("""
                SELECT count(*) FROM pg_stat_activity
                WHERE wait_event_type = 'Lock' AND query ILIKE 'update accounts%'
                """, Integer.class) > 0;
    }

    private ResultActions changeStatus(String status) throws Exception {
        return send(accountId, "{\"status\": \"" + status + "\"}");
    }

    private ResultActions send(UUID id, String body) throws Exception {
        return mvc.perform(patch("/api/v1/accounts/{id}/status", id)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private Account stored() {
        return accounts.findById(accountId).orElseThrow();
    }

    /** PostgreSQL changes xmin whenever a row is written, even if no value differs. */
    private String rowVersion() {
        return jdbc.queryForObject("SELECT xmin || '/' || version || '/' || updated_at FROM accounts WHERE id = ?",
                String.class, accountId);
    }
}
