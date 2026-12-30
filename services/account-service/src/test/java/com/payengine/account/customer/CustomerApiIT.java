package com.payengine.account.customer;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.jayway.jsonpath.JsonPath;
import com.payengine.account.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.endsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@IntegrationTest
class CustomerApiIT {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void createsAndRetrievesCustomer() throws Exception {
        String email = uniqueEmail();

        MvcResult created = create("  John ", "Smith", email)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.firstName").value("John"))
                .andExpect(jsonPath("$.lastName").value("Smith"))
                .andExpect(jsonPath("$.email").value(email))
                .andReturn();

        String body = created.getResponse().getContentAsString();
        String id = JsonPath.read(body, "$.id");
        assertThat(created.getResponse().getHeader("Location")).endsWith("/api/v1/customers/" + id);

        mvc.perform(get("/api/v1/customers/{id}", id))
                .andExpect(status().isOk())
                .andExpect(content().json(body));
    }

    @Test
    void normalizesEmail() throws Exception {
        String email = uniqueEmail();

        create("John", "Smith", "  " + email.toUpperCase() + " ")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value(email));
    }

    @Test
    void rejectsDuplicateEmail() throws Exception {
        String email = uniqueEmail();
        create("John", "Smith", email).andExpect(status().isCreated());

        create("Jane", "Smith", email)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_EMAIL"));
    }

    @Test
    void rejectsDuplicateEmailThatDiffersOnlyByCase() throws Exception {
        String email = uniqueEmail();
        create("John", "Smith", email).andExpect(status().isCreated());

        create("Jane", "Smith", email.toUpperCase())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_EMAIL"));
    }

    @Test
    void createsOnlyOneCustomerWhenDuplicatesArriveTogether() throws Exception {
        String email = uniqueEmail();
        int requests = 8;
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> responses = new ArrayList<>();

        try (ExecutorService executor = Executors.newFixedThreadPool(requests)) {
            for (int i = 0; i < requests; i++) {
                responses.add(executor.submit(() -> {
                    start.await();
                    return create("John", "Smith", email).andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
        }

        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> response : responses) {
            statuses.add(response.get());
        }
        assertThat(statuses).containsOnlyOnce(201).containsOnly(201, 409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM customers WHERE email = ?", Integer.class, email))
                .isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-an-email", "john@", "@example.com", "jöhn@example.com"})
    void rejectsInvalidEmail(String email) throws Exception {
        create("John", "Smith", email)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("email"));
    }

    @Test
    void rejectsMissingAndBlankFields() throws Exception {
        createFrom("""
                {"firstName": "   "}
                """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[*].field", contains("email", "firstName", "lastName")));
    }

    @Test
    void rejectsControlCharactersThatPostgresCannotStore() throws Exception {
        create("Jo\\u0000hn", "Smith", uniqueEmail())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("firstName"));
    }

    @Test
    void reportsUnknownCustomer() throws Exception {
        UUID id = UUID.randomUUID();

        mvc.perform(get("/api/v1/customers/{id}", id))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("CUSTOMER_NOT_FOUND"))
                .andExpect(jsonPath("$.instance", endsWith(id.toString())));
    }

    private ResultActions create(String firstName, String lastName, String email) throws Exception {
        return createFrom("""
                {"firstName": "%s", "lastName": "%s", "email": "%s"}
                """.formatted(firstName, lastName, email));
    }

    private ResultActions createFrom(String body) throws Exception {
        return mvc.perform(post("/api/v1/customers")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private static String uniqueEmail() {
        return "john." + UUID.randomUUID() + "@example.com";
    }
}
