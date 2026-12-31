package com.payengine.account.account;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.payengine.account.IntegrationTest;
import com.payengine.account.customer.Customer;
import com.payengine.account.customer.CustomerRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@IntegrationTest
class AccountApiIT {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private CustomerRepository customers;

    private UUID customerId;

    @BeforeEach
    void createCustomer() {
        String email = "owner." + UUID.randomUUID() + "@example.com";
        customerId = customers.save(new Customer("John", "Smith", email)).getId();
    }

    @Test
    void createsAndRetrievesAccount() throws Exception {
        MvcResult created = create(customerId, "CHECKING", "USD")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.accountNumber", matchesPattern("PE[0-9]{12}")))
                .andExpect(jsonPath("$.customerId").value(customerId.toString()))
                .andExpect(jsonPath("$.customerName").value("John Smith"))
                .andExpect(jsonPath("$.accountType").value("CHECKING"))
                .andExpect(jsonPath("$.currency").value("USD"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.balance").doesNotExist())
                .andReturn();

        String body = created.getResponse().getContentAsString();
        String id = JsonPath.read(body, "$.id");
        assertThat(created.getResponse().getHeader("Location")).endsWith("/api/v1/accounts/" + id);

        mvc.perform(get("/api/v1/accounts/{id}", id))
                .andExpect(status().isOk())
                .andExpect(content().json(body));
    }

    @Test
    void givesEveryAccountItsOwnNumber() throws Exception {
        Set<String> numbers = new HashSet<>();
        for (int i = 0; i < 10; i++) {
            numbers.add(read(create(customerId, "SAVINGS", "USD"), "$.accountNumber"));
        }
        assertThat(numbers).hasSize(10);
    }

    @Test
    void rejectsUnknownCustomer() throws Exception {
        create(UUID.randomUUID(), "CHECKING", "USD")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("CUSTOMER_NOT_FOUND"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "CHECKING | EUR | currency    | must be one of: USD",
            "BUSINESS | USD | accountType | must be one of: CHECKING, SAVINGS"
    })
    void rejectsUnsupportedValues(String type, String currency, String field, String message) throws Exception {
        create(customerId, type, currency)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value(field))
                .andExpect(jsonPath("$.errors[0].message").value(message));
    }

    @Test
    void rejectsNumericEnumValues() throws Exception {
        createFrom("""
                {"customerId": "%s", "accountType": 0, "currency": "USD"}
                """.formatted(customerId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("accountType"));
    }

    @Test
    void rejectsMissingFields() throws Exception {
        createFrom("{}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors", hasSize(3)));
    }

    @Test
    void reportsUnknownAccount() throws Exception {
        mvc.perform(get("/api/v1/accounts/{id}", UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ACCOUNT_NOT_FOUND"));
    }

    @Test
    void returnsEachAccountOnceAcrossPages() throws Exception {
        for (int i = 0; i < 5; i++) {
            create(customerId, "CHECKING", "USD").andExpect(status().isCreated());
        }

        // Every account has the same type, so only the tie-breaker keeps the order stable.
        List<String> ids = new ArrayList<>();
        for (int page = 0; page < 3; page++) {
            ids.addAll(read(search("sort=accountType&size=2&page=" + page)
                    .andExpect(jsonPath("$.page").value(page))
                    .andExpect(jsonPath("$.size").value(2))
                    .andExpect(jsonPath("$.totalElements").value(5))
                    .andExpect(jsonPath("$.totalPages").value(3)), "$.content[*].id"));
        }
        assertThat(ids).hasSize(5).doesNotHaveDuplicates();
    }

    @Test
    void sortsNewestFirstByDefault() throws Exception {
        String first = read(create(customerId, "CHECKING", "USD"), "$.id");
        String second = read(create(customerId, "CHECKING", "USD"), "$.id");

        List<String> byDefault = read(search("").andExpect(jsonPath("$.size").value(20)), "$.content[*].id");
        List<String> ascending = read(search("sort=createdAt,asc"), "$.content[*].id");

        assertThat(byDefault).containsExactly(second, first);
        assertThat(ascending).containsExactly(first, second);
    }

    @Test
    void filtersAccounts() throws Exception {
        create(customerId, "CHECKING", "USD").andExpect(status().isCreated());
        create(customerId, "SAVINGS", "USD").andExpect(status().isCreated());

        search("").andExpect(jsonPath("$.content[*].customerId", everyItem(is(customerId.toString()))))
                .andExpect(jsonPath("$.totalElements").value(2));
        search("accountType=SAVINGS").andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].accountType").value("SAVINGS"));
        search("status=ACTIVE").andExpect(jsonPath("$.totalElements").value(2));
        search("status=FROZEN").andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void findsSeveralAccountsAtOnceWithTheNamesOfTheirCustomers() throws Exception {
        UUID other = customers.save(new Customer("Zoë", "Müller", UUID.randomUUID() + "@example.com")).getId();
        String first = read(create(customerId, "CHECKING", "USD"), "$.id");
        String second = read(create(other, "SAVINGS", "USD"), "$.id");
        create(customerId, "CHECKING", "USD");

        ResultActions found = mvc.perform(get("/api/v1/accounts?sort=createdAt&id={a}&id={b}&id={c}&id=", first,
                second, UUID.randomUUID())).andExpect(status().isOk());

        assertThat(AccountApiIT.<List<String>>read(found, "$.content[*].id")).containsExactly(first, second);
        assertThat(AccountApiIT.<List<String>>read(found, "$.content[*].customerName"))
                .containsExactly("John Smith", "Zoë Müller");
    }

    @Test
    void searchesByNameAndAccountNumber() throws Exception {
        // Letters only, so that it cannot be part of another test's name.
        String unique = UUID.randomUUID().toString().replaceAll("[^a-f]", "") + "xyz";
        UUID owner = customers.save(new Customer("Mary%", unique + "_Jones", unique + "@example.com")).getId();
        String account = create(owner, "CHECKING", "USD").andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(account, "$.id");
        String number = JsonPath.read(account, "$.accountNumber");

        assertThat(searchAll(unique)).containsExactly(id);
        assertThat(searchAll("mary% " + unique.toUpperCase())).containsExactly(id);
        assertThat(searchAll(unique + "_jo")).containsExactly(id);
        assertThat(searchAll(unique + "%jo")).as("% is an ordinary character").isEmpty();
        assertThat(searchAll(number)).containsExactly(id);
        assertThat(searchAll(number.toLowerCase().substring(0, 10))).contains(id);
        assertThat(searchAll(number.substring(2))).as("only the beginning of the number counts").isEmpty();
        assertThat(searchAll(unique + "@example.com")).as("email addresses are private").isEmpty();
    }

    @Test
    void refusesTooManyIds() throws Exception {
        String ids = ("id=" + UUID.randomUUID() + "&").repeat(51);
        mvc.perform(get("/api/v1/accounts?" + ids)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("id"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "id=1                | id",
            "size=101            | size",
            "size=0              | size",
            "page=-1             | page",
            "page=2147483647     | page",
            "sort=customerId     | sort",
            "sort=status,upwards | sort",
            "status=CLOSED       | status",
            "accountType=other   | accountType"
    })
    void rejectsInvalidSearchParameters(String parameters, String field) throws Exception {
        mvc.perform(get("/api/v1/accounts?" + parameters))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors", hasSize(1)))
                .andExpect(jsonPath("$.errors[0].field").value(field));
    }

    private List<String> searchAll(String text) throws Exception {
        return read(mvc.perform(get("/api/v1/accounts?size=100&search={text}", text)).andExpect(status().isOk()),
                "$.content[*].id");
    }

    private ResultActions create(UUID owner, String type, String currency) throws Exception {
        return createFrom("""
                {"customerId": "%s", "accountType": "%s", "currency": "%s"}
                """.formatted(owner, type, currency));
    }

    private ResultActions createFrom(String body) throws Exception {
        return mvc.perform(post("/api/v1/accounts").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions search(String parameters) throws Exception {
        return mvc.perform(get("/api/v1/accounts?customerId=" + customerId + "&" + parameters))
                .andExpect(status().isOk());
    }

    private static <T> T read(ResultActions result, String path) throws Exception {
        return JsonPath.read(result.andReturn().getResponse().getContentAsString(), path);
    }
}
