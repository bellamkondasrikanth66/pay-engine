package com.payengine.account;

import java.util.UUID;
import java.util.stream.Stream;

import com.payengine.account.customer.CustomerService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@IntegrationTest
class ErrorResponseIT {

    @Autowired
    private MockMvc mvc;

    @MockitoSpyBean
    private CustomerService customerService;

    static Stream<Arguments> failingRequests() {
        String customers = "/api/v1/customers";
        return Stream.of(
                Arguments.of(postJson(customers, "{}"), 400, "VALIDATION_FAILED", customers),
                Arguments.of(postJson(customers, "{not json"), 400, "MALFORMED_REQUEST", customers),
                Arguments.of(get(customers + "/123"), 400, "VALIDATION_FAILED", customers + "/123"),
                Arguments.of(get(customers + "/" + new UUID(0, 0)), 404, "CUSTOMER_NOT_FOUND",
                        customers + "/" + new UUID(0, 0)),
                Arguments.of(get("/api/v1/unknown"), 404, "NOT_FOUND", "/api/v1/unknown"),
                Arguments.of(delete(customers), 405, "METHOD_NOT_ALLOWED", customers),
                Arguments.of(post(customers).contentType(MediaType.TEXT_PLAIN).content("x"), 415,
                        "UNSUPPORTED_MEDIA_TYPE", customers));
    }

    @ParameterizedTest(name = "{1} {2} {3}")
    @MethodSource("failingRequests")
    void everyErrorHasTheSameShape(MockHttpServletRequestBuilder request, int status, String code, String path)
            throws Exception {
        expectProblem(mvc.perform(request), status, code, path);
    }

    @Test
    void hidesDetailsOfUnexpectedErrors() throws Exception {
        doThrow(new IllegalStateException("SELECT secret FROM internals")).when(customerService).get(any());
        String path = "/api/v1/customers/" + UUID.randomUUID();

        expectProblem(mvc.perform(get(path)), 500, "INTERNAL_ERROR", path)
                .andExpect(content().string(not(containsString("SELECT"))))
                .andExpect(content().string(not(containsString("Exception"))));
    }

    private static MockHttpServletRequestBuilder postJson(String path, String body) {
        return post(path).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static ResultActions expectProblem(ResultActions result, int status, String code, String path)
            throws Exception {
        return result
                .andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.title").isNotEmpty())
                .andExpect(jsonPath("$.detail").isNotEmpty())
                .andExpect(jsonPath("$.instance").value(path))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.code").value(code));
    }
}
