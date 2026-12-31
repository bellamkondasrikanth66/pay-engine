package com.payengine.account.demo;

import java.net.URI;
import java.net.http.HttpClient;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.payengine.account.correlation.CorrelationId;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Calls the other services as this service, in the workspace of the current thread. All requests
 * that create something carry fixed keys, so a repetition never has a second effect.
 */
@Component
class DemoServices {

    private static final String WORKSPACE = "/internal/v1/workspaces/{id}";

    private final Map<Service, RestClient> clients = new EnumMap<>(Service.class);

    private final JsonMapper json;

    DemoServices(RestClient.Builder builder, DemoProperties demo, JsonMapper json) {
        this.json = json;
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

    void register(Service service, UUID workspace) {
        send(service, HttpMethod.PUT, WORKSPACE, null, null, workspace).expectSuccess();
    }

    void retire(Service service, UUID workspace) {
        send(service, HttpMethod.POST, WORKSPACE + "/retirement", null, null, workspace).expectSuccess();
    }

    /** @return false if the service still has unfinished work in the workspace */
    boolean purge(Service service, UUID workspace) {
        Answer answer = send(service, HttpMethod.DELETE, WORKSPACE, null, null, workspace);
        if (answer.status().isSameCodeAs(HttpStatus.CONFLICT)) {
            return false;
        }
        answer.expectSuccess();
        return true;
    }

    void openWallet(UUID account) {
        send(Service.LEDGER, HttpMethod.POST, "/internal/v1/ledger/accounts", null, Map.of("accountId", account))
                .expectSuccess();
    }

    void deposit(String key, UUID referenceId, UUID account, String amount) {
        send(Service.LEDGER, HttpMethod.POST, "/internal/v1/ledger/deposits", key, Map.of(
                "accountId", account, "amount", amount, "currency", "USD", "referenceId", referenceId,
                "description", "Initial virtual balance")).expectSuccess();
    }

    /** @return the payment in its current state, even if it was refused */
    JsonNode pay(String key, UUID from, UUID to, String amount, String description) {
        return send(Service.PAYMENT, HttpMethod.POST, "/api/v1/payments", key, Map.of(
                "sourceAccountId", from, "destinationAccountId", to, "amount", amount, "currency", "USD",
                "description", description)).resource("payment");
    }

    JsonNode refund(String key, UUID payment, String reason) {
        return send(Service.PAYMENT, HttpMethod.POST, "/api/v1/payments/{id}/refund", key, Map.of("reason", reason),
                payment).resource("refund");
    }

    /** Newest first. */
    List<JsonNode> notifications() {
        return send(Service.NOTIFICATION, HttpMethod.GET, "/api/v1/notifications?size=100", null, null)
                .expectSuccess().path("content").values().stream().toList();
    }

    void markAsRead(String notification) {
        send(Service.NOTIFICATION, HttpMethod.PATCH, "/api/v1/notifications/{id}/read", null, null, notification)
                .expectSuccess();
    }

    private Answer send(Service service, HttpMethod method, String path, String key, Object body, Object... variables) {
        RestClient.RequestBodySpec request = clients.get(service).method(method).uri(path, variables)
                .header(CorrelationId.HEADER, CorrelationId.current());
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        if (body != null) {
            request.body(body);
        }
        try {
            return request.exchange((sent, response) -> {
                byte[] content = response.getBody().readAllBytes();
                return new Answer(service, response.getStatusCode(),
                        content.length == 0 ? json.missingNode() : json.readTree(content));
            });
        }
        catch (RestClientException | JacksonException ex) {
            throw new DemoStepException(service + "_NO_USABLE_RESPONSE", ex);
        }
    }

    enum Service {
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

    private record Answer(Service service, HttpStatusCode status, JsonNode body) {

        JsonNode expectSuccess() {
            if (!status.is2xxSuccessful()) {
                throw new DemoStepException(service + "_HTTP_" + status.value());
            }
            return body;
        }

        /** An unsuccessful payment is described within the error response. */
        JsonNode resource(String property) {
            return body.path(property).isObject() ? body.path(property) : expectSuccess();
        }
    }
}
