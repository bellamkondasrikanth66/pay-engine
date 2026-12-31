package com.payengine.account.correlation;

import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;

import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

class CorrelationIdFilterTest {

    private final AtomicReference<String> logged = new AtomicReference<>();

    @Test
    void idOfTheRequestIsLoggedAndReturned() throws Exception {
        assertThat(returnedFor("order-4711")).isEqualTo("order-4711");

        assertThat(logged).hasValue("order-4711");
        assertThat(MDC.get("correlationId")).as("not left for the next request of this thread").isNull();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "a b", "a\nb", "<script>"})
    void missingOrUnsafeIdIsReplaced(String value) throws Exception {
        String returned = returnedFor(value);

        assertThat(returned).matches("[0-9a-f-]{36}");
        assertThat(logged).hasValue(returned);
    }

    private String returnedFor(String value) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/accounts");
        if (value != null) {
            request.addHeader("X-Correlation-Id", value);
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        new CorrelationIdFilter().doFilter(request, response, (ignored, alsoIgnored) ->
                logged.set(MDC.get("correlationId")));
        return response.getHeader("X-Correlation-Id");
    }
}
