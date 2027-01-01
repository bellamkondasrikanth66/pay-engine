package com.payengine.account;

import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@IntegrationTest
class ApiDocumentationIT {

    @Autowired
    private MockMvc mvc;

    @Test
    void describesEndpointsConstraintsAndErrors() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths.keys()", containsInAnyOrder(
                        "/api/v1/customers", "/api/v1/customers/{id}",
                        "/api/v1/accounts", "/api/v1/accounts/{id}", "/api/v1/accounts/{id}/status",
                        "/api/v1/simulations", "/api/v1/simulations/{scenarioId}",
                        "/api/v1/simulations/{scenarioId}/recording", "/api/v1/simulations/{scenarioId}/runs",
                        "/api/v1/simulation-runs", "/api/v1/simulation-runs/{id}")))
                .andExpect(jsonPath("$.paths['/api/v1/customers'].post.responses.keys()",
                        containsInAnyOrder("201", "400", "409", "500")))
                .andExpect(jsonPath("$.paths['/api/v1/customers'].post.responses['409']['$ref']")
                        .value("#/components/responses/Conflict"))
                .andExpect(jsonPath("$.components.schemas.CreateCustomerRequest.required",
                        containsInAnyOrder("firstName", "lastName", "email")))
                .andExpect(jsonPath("$.components.schemas.CreateCustomerRequest.properties.email.maxLength")
                        .value(254));
    }

    @Test
    void servesSwaggerUi() throws Exception {
        mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
    }
}
