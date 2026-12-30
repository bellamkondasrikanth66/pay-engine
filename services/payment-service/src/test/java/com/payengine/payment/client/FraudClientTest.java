package com.payengine.payment.client;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import com.payengine.payment.client.ExternalAssessment.RiskLevel;
import com.payengine.payment.client.ExternalAssessment.TriggeredRule;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import org.springframework.web.client.RestClient;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThat;

@WireMockTest
class FraudClientTest {

    private static final String PATH = "/internal/v1/fraud/assessments";

    private static final UUID ASSESSMENT = UUID.randomUUID();

    private static final AssessmentCommand COMMAND = new AssessmentCommand(UUID.randomUUID(), UUID.randomUUID(),
            UUID.randomUUID(), new BigDecimal("200.00"), "USD");

    private static final String ANSWER = """
            {"assessmentId": "%s", "paymentId": "%s", "riskScore": 50, "riskLevel": "MEDIUM", "decision": "REVIEW",
             "triggeredRules": [{"ruleCode": "HIGH_TRANSACTION_AMOUNT", "riskPoints": 50, "ruleVersion": 1}],
             "assessedAt": "2026-01-01T00:00:00Z", "addedLater": true}
            """.formatted(ASSESSMENT, COMMAND.paymentId());

    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();

    private FraudClient client;

    static Stream<ResponseDefinitionBuilder> answersWithoutAnAssessment() {
        return Stream.of(
                aResponse().withStatus(500),
                aResponse().withStatus(503),
                aResponse().withStatus(400),
                aResponse().withStatus(404),
                aResponse().withStatus(409),
                problem(409, "ANOTHER_CONFLICT"),
                aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER),
                okJson("not json"),
                aResponse().withStatus(200),
                okJson("{}"),
                okJson(ANSWER.replace(COMMAND.paymentId().toString(), UUID.randomUUID().toString())),
                okJson(ANSWER.replace("\"REVIEW\"", "\"PROBABLY_FINE\"")),
                okJson(ANSWER.replace("\"REVIEW\"", "null")),
                okJson(ANSWER.replace("\"MEDIUM\"", "null")),
                okJson(ANSWER.replace("\"riskScore\": 50", "\"riskScore\": 101")),
                okJson(ANSWER.replace("\"riskScore\": 50", "\"riskScore\": null")),
                okJson(ANSWER.replace("\"" + ASSESSMENT + "\"", "null")),
                okJson(ANSWER.replace("\"2026-01-01T00:00:00Z\"", "null")),
                okJson(ANSWER.replace("\"HIGH_TRANSACTION_AMOUNT\"", "null")));
    }

    @BeforeEach
    void createClient(WireMockRuntimeInfo server) {
        client = clientFor(server.getHttpBaseUrl(), Duration.ofSeconds(30));
    }

    @Test
    void sendsThePaymentAndReadsTheAssessment() {
        respondWith(okJson(ANSWER));

        ServiceResult<ExternalAssessment> result = client.assess(COMMAND);

        assertThat(result.value()).isEqualTo(new ExternalAssessment(ASSESSMENT, COMMAND.paymentId(), 50,
                RiskLevel.MEDIUM, FraudDecision.REVIEW, List.of(new TriggeredRule("HIGH_TRANSACTION_AMOUNT")),
                Instant.parse("2026-01-01T00:00:00Z")));
        verify(postRequestedFor(urlEqualTo(PATH)).withRequestBody(equalToJson("""
                {"paymentId": "%s", "sourceAccountId": "%s", "destinationAccountId": "%s", "amount": 200.00,
                 "currency": "USD"}
                """.formatted(COMMAND.paymentId(), COMMAND.sourceAccountId(), COMMAND.destinationAccountId()))));
    }

    /** Above all, none of these may look like an approval. */
    @ParameterizedTest
    @MethodSource("answersWithoutAnAssessment")
    void treatsEveryUnclearAnswerAsUnknown(ResponseDefinitionBuilder response) {
        respondWith(response);

        ServiceResult<ExternalAssessment> result = client.assess(COMMAND);

        assertThat(result.outcome()).isEqualTo(CallOutcome.UNKNOWN);
        assertThat(result.errorCode()).isEqualTo("FRAUD_SCREENING_UNAVAILABLE");
        assertThat(result.value()).isNull();
    }

    @ParameterizedTest
    @CsvSource({
            "409, ASSESSMENT_CONFLICT, CONFLICT, FRAUD_SCREENING_FAILED",
            "400, INVALID_FRAUD_REQUEST, INVALID_REQUEST, FRAUD_SCREENING_FAILED",
            "400, INVALID_AMOUNT, INVALID_REQUEST, FRAUD_SCREENING_FAILED",
            "400, UNSUPPORTED_CURRENCY, INVALID_REQUEST, FRAUD_SCREENING_FAILED",
            "503, FRAUD_SERVICE_BUSY, UNAVAILABLE, FRAUD_SCREENING_UNAVAILABLE"
    })
    void recognisesDefiniteRefusals(int status, String code, CallOutcome outcome, String errorCode) {
        respondWith(problem(status, code));

        ServiceResult<ExternalAssessment> result = client.assess(COMMAND);

        assertThat(result.outcome()).isEqualTo(outcome);
        assertThat(result.errorCode()).isEqualTo(errorCode);
        assertThat(result.httpStatus()).isEqualTo(status);
    }

    @Test
    void doesNotWaitLongerThanConfigured(WireMockRuntimeInfo server) {
        respondWith(okJson(ANSWER).withFixedDelay(5_000));

        assertThat(clientFor(server.getHttpBaseUrl(), Duration.ofMillis(100)).assess(COMMAND).outcome())
                .isEqualTo(CallOutcome.UNKNOWN);
    }

    @Test
    void treatsUnreachableServiceAsUnavailable() {
        assertThat(clientFor("http://localhost:1", Duration.ofSeconds(30)).assess(COMMAND).outcome())
                .isEqualTo(CallOutcome.UNAVAILABLE);
    }

    @Test
    void countsCallsByOutcome() {
        respondWith(aResponse().withStatus(500));
        client.assess(COMMAND);

        assertThat(calls(CallOutcome.UNKNOWN)).isEqualTo(1);
        assertThat(calls(CallOutcome.SUCCEEDED)).isZero();
    }

    private long calls(CallOutcome outcome) {
        return metrics.get("payengine.payments.fraud.calls").tag("outcome", outcome.name()).timer().count();
    }

    private FraudClient clientFor(String url, Duration responseTimeout) {
        return new FraudClient(ServiceClientConfiguration.build(RestClient.builder(), "fraud-service",
                new ServiceProperties.Endpoint(URI.create(url), Duration.ofSeconds(30), responseTimeout)), metrics);
    }

    private static void respondWith(ResponseDefinitionBuilder response) {
        stubFor(post(urlEqualTo(PATH)).willReturn(response));
    }

    private static ResponseDefinitionBuilder problem(int status, String code) {
        return aResponse().withStatus(status).withHeader("Content-Type", "application/problem+json")
                .withBody("{\"status\": %d, \"code\": \"%s\"}".formatted(status, code));
    }
}
