package com.payengine.payment.client;

import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Has the fraud service assess payments. Must not run while a transaction is open.
 *
 * <p>Anything other than a usable assessment is reported as a problem, never as an approval.
 * Asking again is always safe, because the fraud service assesses a payment only once.
 */
@Component
@Transactional(propagation = Propagation.NEVER)
public class FraudClient {

    private static final String METRIC = "payengine.payments.fraud.calls";

    private static final Set<String> INVALID_REQUEST_CODES =
            Set.of("INVALID_FRAUD_REQUEST", "INVALID_AMOUNT", "UNSUPPORTED_CURRENCY");

    private final RestClient http;

    private final MeterRegistry metrics;

    public FraudClient(RestClient fraudServiceHttp, MeterRegistry metrics) {
        this.http = fraudServiceHttp;
        this.metrics = metrics;
        // Registered now, so that a counter that is still zero is visible too.
        Stream.of(CallOutcome.SUCCEEDED, CallOutcome.UNAVAILABLE, CallOutcome.UNKNOWN, CallOutcome.CONFLICT,
                CallOutcome.INVALID_REQUEST).forEach(this::timer);
    }

    public ServiceResult<ExternalAssessment> assess(AssessmentCommand command) {
        long start = System.nanoTime();
        ServiceResult<ExternalAssessment> result = request(command);
        timer(result.outcome()).record(System.nanoTime() - start, TimeUnit.NANOSECONDS);
        return result;
    }

    private ServiceResult<ExternalAssessment> request(AssessmentCommand command) {
        try {
            ExternalAssessment assessment = http.post().uri("/internal/v1/fraud/assessments")
                    .contentType(MediaType.APPLICATION_JSON).body(command)
                    .retrieve().body(ExternalAssessment.class);
            if (assessment != null && assessment.answers(command)) {
                return ServiceResult.succeeded(200, assessment);
            }
            return notScreened(CallOutcome.UNKNOWN, 200);
        }
        catch (RestClientResponseException ex) {
            return refused(ex);
        }
        catch (RestClientException ex) {
            return notScreened(ServiceFailures.neverSent(ex) ? CallOutcome.UNAVAILABLE : CallOutcome.UNKNOWN, null);
        }
    }

    private static ServiceResult<ExternalAssessment> refused(RestClientResponseException ex) {
        int status = ex.getStatusCode().value();
        String code = ServiceFailures.codeOf(ex);
        if (status == 409 && "ASSESSMENT_CONFLICT".equals(code)) {
            return impossible(CallOutcome.CONFLICT, status);
        }
        if (status == 400 && INVALID_REQUEST_CODES.contains(code)) {
            return impossible(CallOutcome.INVALID_REQUEST, status);
        }
        boolean busy = status == 503 && "FRAUD_SERVICE_BUSY".equals(code);
        return notScreened(busy ? CallOutcome.UNAVAILABLE : CallOutcome.UNKNOWN, status);
    }

    private static ServiceResult<ExternalAssessment> notScreened(CallOutcome outcome, Integer httpStatus) {
        return ServiceResult.unsuccessful(outcome, httpStatus, "FRAUD_SCREENING_UNAVAILABLE",
                "The payment could not be screened yet. No money was moved.");
    }

    /** Asking again would get the same refusal. */
    private static ServiceResult<ExternalAssessment> impossible(CallOutcome outcome, int httpStatus) {
        return ServiceResult.unsuccessful(outcome, httpStatus, "FRAUD_SCREENING_FAILED",
                "The payment could not be screened and is held for review. No money was moved.");
    }

    private Timer timer(CallOutcome outcome) {
        return Timer.builder(METRIC).description("Requests for a fraud assessment")
                .tag("outcome", outcome.name()).register(metrics);
    }
}
