package com.payengine.payment.client;

import java.net.ConnectException;
import java.net.http.HttpConnectTimeoutException;

import org.springframework.http.ProblemDetail;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

final class ServiceFailures {

    private ServiceFailures() {
    }

    /** Whether no connection was made, which proves that the request was never sent. */
    static boolean neverSent(RestClientException ex) {
        return ex instanceof ResourceAccessException
                && (ex.getCause() instanceof ConnectException || ex.getCause() instanceof HttpConnectTimeoutException);
    }

    /**
     * The code in a PayEngine error response, or an empty string. Without a code, the
     * response may come from something other than the service, such as a proxy.
     */
    static String codeOf(RestClientResponseException ex) {
        ProblemDetail problem = problemOf(ex);
        return problem != null && problem.getProperties() != null
                && problem.getProperties().get("code") instanceof String code ? code : "";
    }

    static String detailOf(RestClientResponseException ex) {
        ProblemDetail problem = problemOf(ex);
        return problem == null ? null : problem.getDetail();
    }

    private static ProblemDetail problemOf(RestClientResponseException ex) {
        try {
            return ex.getResponseBodyAs(ProblemDetail.class);
        }
        catch (RestClientException unreadable) {
            return null;
        }
    }
}
