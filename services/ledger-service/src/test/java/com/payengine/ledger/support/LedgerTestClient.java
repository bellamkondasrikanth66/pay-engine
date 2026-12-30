package com.payengine.ledger.support;

import java.math.BigDecimal;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;

import org.springframework.boot.test.context.TestComponent;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Calls the ledger's API the way another service would. */
@TestComponent
public class LedgerTestClient {

    private final MockMvc mvc;

    private final AccountServiceStub accountService;

    private final LedgerDatabase database;

    LedgerTestClient(MockMvc mvc, AccountServiceStub accountService, LedgerDatabase database) {
        this.mvc = mvc;
        this.accountService = accountService;
        this.database = database;
    }

    /** Creates an active account with a ledger account and, if positive, an opening deposit. */
    public UUID openAccount(String openingDeposit) {
        UUID id = UUID.randomUUID();
        accountService.hasAccount(id, "ACTIVE");
        assertThat(provision(id).status()).isEqualTo(201);
        if (new BigDecimal(openingDeposit).signum() > 0) {
            assertThat(deposit(id, openingDeposit).status()).isEqualTo(201);
        }
        return id;
    }

    public Response provision(UUID accountId) {
        return send(post("/internal/v1/ledger/accounts"), "{\"accountId\": \"" + accountId + "\"}");
    }

    public Response deposit(UUID accountId, String amount) {
        return deposit(newKey(), depositBody(accountId, amount, UUID.randomUUID()));
    }

    public Response deposit(String key, String body) {
        return send(post("/internal/v1/ledger/deposits").header("Idempotency-Key", key), body);
    }

    public Response transfer(UUID source, UUID destination, String amount) {
        return transfer(newKey(), transferBody(source, destination, amount, UUID.randomUUID()));
    }

    public Response transfer(String key, String body) {
        return send(post("/internal/v1/ledger/transfers").header("Idempotency-Key", key), body);
    }

    public Response reverse(String transactionId) {
        return reverse(newKey(), transactionId, reversalBody(UUID.randomUUID()));
    }

    public Response reverse(String key, String transactionId, String body) {
        return send(post("/internal/v1/ledger/transactions/{id}/reverse", transactionId)
                .header("Idempotency-Key", key), body);
    }

    public Response read(String path, Object... variables) {
        return perform(get(path, variables));
    }

    public String balance(UUID accountId) {
        // The raw text shows whether two decimal places are always present.
        String body = read("/api/v1/ledger/accounts/{id}/balance", accountId).body();
        return body.replaceAll(".*\"balance\":([^,}]*).*", "$1");
    }

    /** Recalculates every balance from the journal and compares it with the stored one. */
    public void assertBalancesMatchJournal() {
        assertThat(database.asService().queryForList("SELECT * FROM balance_discrepancies")).isEmpty();
    }

    public static String newKey() {
        return UUID.randomUUID().toString();
    }

    public static String depositBody(UUID accountId, String amount, UUID referenceId) {
        return """
                {"accountId": "%s", "amount": %s, "currency": "USD", "referenceId": "%s"}
                """.formatted(accountId, amount, referenceId);
    }

    public static String transferBody(UUID source, UUID destination, String amount, UUID referenceId) {
        return """
                {"sourceAccountId": "%s", "destinationAccountId": "%s", "amount": %s, "currency": "USD",
                 "referenceId": "%s", "description": "Rent"}
                """.formatted(source, destination, amount, referenceId);
    }

    public static String reversalBody(UUID referenceId) {
        return "{\"referenceId\": \"" + referenceId + "\"}";
    }

    public Response send(MockHttpServletRequestBuilder request, String body) {
        return perform(request.contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private Response perform(MockHttpServletRequestBuilder request) {
        try {
            MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
            return new Response(response.getStatus(), response.getContentAsString(),
                    response.getHeader("Idempotent-Replayed"), response.getHeader("Location"));
        }
        catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    public record Response(int status, String body, String replayed, String location) {

        public <T> T get(String path) {
            return JsonPath.read(body, path);
        }

        public String id() {
            return get("$.id");
        }

        public void assertProblem(int expectedStatus, String expectedCode) {
            assertThat(status).as(body).isEqualTo(expectedStatus);
            assertThat(this.<String>get("$.code")).isEqualTo(expectedCode);
        }
    }
}
