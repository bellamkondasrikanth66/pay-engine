package com.payengine.fraud.assessment;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.payengine.fraud.FraudServiceApplication;
import com.payengine.fraud.support.FraudDatabase;
import com.payengine.fraud.support.FraudTestClient;
import com.payengine.fraud.support.IntegrationTest;
import com.payengine.fraud.support.MutableClock;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

import static com.payengine.fraud.support.FraudTestClient.body;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Starts a second, complete instance on the same database. It shares no memory with the
 * first one, so it knows only what was stored. It runs without the local profile.
 */
@IntegrationTest
class RestartIT {

    @Autowired
    private FraudTestClient fraud;

    @Autowired
    private FraudDatabase database;

    @Autowired
    private MutableClock clock;

    @Autowired
    private Environment environment;

    private final UUID source = UUID.randomUUID();

    private final UUID destination = UUID.randomUUID();

    @Test
    void anotherInstanceKnowsTheAssessmentAndTheEarlierAttempts() {
        String request = body(UUID.randomUUID(), source, destination, "10.00");
        String first = fraud.assess(request).assertDecision(0, "ALLOW").body();
        for (int i = 0; i < 4; i++) {
            fraud.assess(source, destination, "10.00").assertDecision(0, "ALLOW");
        }

        try (ConfigurableApplicationContext instance = startInstance()) {
            assertThat(send(instance, HttpMethod.POST, "/internal/v1/fraud/assessments", request).getBody())
                    .isEqualTo(first);
            String sixth = send(instance, HttpMethod.POST, "/internal/v1/fraud/assessments",
                    body(UUID.randomUUID(), source, destination, "10.00")).getBody();
            assertThat(JsonPath.<String>read(sixth, "$.decision")).isEqualTo("REVIEW");
        }
        assertThat(database.count("risk_assessments", "source_account_id = ?", source)).isEqualTo(6);
    }

    @Test
    void rulesCannotBeChangedWithoutTheLocalProfile() {
        String id = fraud.rule("HIGH_TRANSACTION_AMOUNT").get("$.id");
        String before = fraud.read("/api/v1/fraud/rules/" + id).body();

        try (ConfigurableApplicationContext instance = startInstance()) {
            ResponseEntity<String> response = send(instance, HttpMethod.PATCH, "/api/v1/fraud/rules/" + id,
                    "{\"expectedVersion\": 1, \"changeReason\": \"Test\", \"enabled\": false}");

            assertThat(response.getStatusCode().value()).isEqualTo(405);
        }
        assertThat(fraud.read("/api/v1/fraud/rules/" + id).body()).isEqualTo(before);
    }

    private ConfigurableApplicationContext startInstance() {
        SpringApplicationBuilder application = new SpringApplicationBuilder(FraudServiceApplication.class)
                .initializers(context -> ((GenericApplicationContext) context).registerBean("testClock",
                        Clock.class, () -> clock, definition -> definition.setPrimary(true)));
        // Passed as arguments, because environment variables would override anything weaker. The
        // instance could then use the development database instead of the test's container.
        List<String> arguments = new ArrayList<>(List.of(
                // Its own consumer group, so that it does not take partitions away from the other tests.
                "--server.port=0", "--FRAUD_CONSUMER_GROUP=fraud-service-restart-test"));
        for (String name : new String[] {"FRAUD_DB_HOST", "POSTGRES_PORT", "FRAUD_DB_PASSWORD",
                "FRAUD_DB_OWNER_PASSWORD", "KAFKA_BOOTSTRAP_SERVERS"}) {
            arguments.add("--" + name + "=" + environment.getRequiredProperty(name));
        }
        return application.run(arguments.toArray(String[]::new));
    }

    private static ResponseEntity<String> send(ConfigurableApplicationContext instance, HttpMethod method,
            String path, String body) {
        return RestClient.create("http://localhost:" + instance.getEnvironment().getProperty("local.server.port"))
                .method(method).uri(path).contentType(MediaType.APPLICATION_JSON).body(body)
                .exchange((request, response) -> ResponseEntity.status(response.getStatusCode())
                        .body(new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8)));
    }
}
