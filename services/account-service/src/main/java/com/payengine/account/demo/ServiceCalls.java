package com.payengine.account.demo;

import java.net.URI;
import java.net.http.HttpClient;
import java.util.EnumMap;
import java.util.Map;

import com.payengine.account.correlation.CorrelationId;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Sends requests to the other services as this service, in the workspace of the current thread. */
@Component
public class ServiceCalls {

    private final Map<Service, RestClient> clients = new EnumMap<>(Service.class);

    private final JsonMapper json;

    ServiceCalls(RestClient.Builder builder, DemoProperties demo, JsonMapper json) {
        // Amounts are never read as floating-point numbers.
        this.json = json.rebuild().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES).build();
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(demo.connectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build());
        requests.setReadTimeout(demo.responseTimeout());
        for (Service service : Service.values()) {
            clients.put(service, builder.clone().baseUrl(service.url(demo.services())).requestFactory(requests).build());
        }
    }

    public Answer get(Service service, String path, Object... variables) {
        return send(service, HttpMethod.GET, path, Map.of(), null, variables);
    }

    /**
     * @param headers in addition to those that every request has
     * @param body    null if there is none
     * @throws DemoStepException if there is no answer, or if it is not JSON
     */
    public Answer send(Service service, HttpMethod method, String path, Map<String, String> headers, Object body,
            Object... variables) {
        RestClient.RequestBodySpec request = clients.get(service).method(method).uri(path, variables)
                .header(CorrelationId.HEADER, CorrelationId.current());
        headers.forEach(request::header);
        if (body != null) {
            request.body(body);
        }
        try {
            return request.exchange((sent, response) -> {
                byte[] content = response.getBody().readAllBytes();
                return new Answer(service, response.getStatusCode(), response.getHeaders(),
                        content.length == 0 ? json.missingNode() : json.readTree(content));
            });
        }
        catch (RestClientException | JacksonException ex) {
            throw new DemoStepException(service + "_NO_USABLE_RESPONSE", ex);
        }
    }

    public enum Service {
        // In this order their records are removed: first whoever could still cause new ones.
        PAYMENT, LEDGER, FRAUD, NOTIFICATION, RECONCILIATION;

        private URI url(DemoProperties.Services urls) {
            return switch (this) {
                case PAYMENT -> urls.payment();
                case LEDGER -> urls.ledger();
                case FRAUD -> urls.fraud();
                case NOTIFICATION -> urls.notification();
                case RECONCILIATION -> urls.reconciliation();
            };
        }
    }

    public record Answer(Service service, HttpStatusCode status, HttpHeaders headers, JsonNode body) {

        public JsonNode expectSuccess() {
            if (!status.is2xxSuccessful()) {
                throw new DemoStepException(service + "_HTTP_" + status.value());
            }
            return body;
        }

        /** An unsuccessful payment is described within the error response. */
        public JsonNode resource(String property) {
            return body.path(property).isObject() ? body.path(property) : expectSuccess();
        }
    }
}
