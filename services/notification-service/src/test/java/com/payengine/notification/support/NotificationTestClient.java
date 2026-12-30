package com.payengine.notification.support;

import java.net.URI;

import com.jayway.jsonpath.JsonPath;

import org.springframework.boot.test.context.TestComponent;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;

/** Calls the notification API the way a client would. */
@TestComponent
public class NotificationTestClient {

    private final MockMvc mvc;

    NotificationTestClient(MockMvc mvc) {
        this.mvc = mvc;
    }

    /** @param pathAndQuery used as it is, so it must already be encoded */
    public Response read(String pathAndQuery) {
        return perform(get(URI.create(pathAndQuery)));
    }

    public Response markAsRead(Object id) {
        return perform(patch("/api/v1/notifications/{id}/read", id));
    }

    public Response perform(MockHttpServletRequestBuilder request) {
        try {
            MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
            return new Response(response.getStatus(), response.getContentAsString(),
                    response.getHeader("X-Correlation-Id"));
        }
        catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    public record Response(int status, String body, String correlationId) {

        public <T> T get(String path) {
            return JsonPath.read(body, path);
        }

        public Response assertOk() {
            assertThat(status).as(body).isEqualTo(200);
            return this;
        }

        public Response assertProblem(int expectedStatus, String expectedCode) {
            assertThat(status).as(body).isEqualTo(expectedStatus);
            assertThat(this.<String>get("$.code")).isEqualTo(expectedCode);
            return this;
        }
    }
}
