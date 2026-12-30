package com.payengine.payment.review;

import java.util.List;
import java.util.UUID;

import com.payengine.payment.client.FraudDecision;
import com.payengine.payment.support.FraudServiceStub;
import com.payengine.payment.support.IntegrationTest;
import com.payengine.payment.support.PaymentDatabase;
import com.payengine.payment.support.PaymentTestClient;
import com.payengine.payment.support.PaymentTestClient.Response;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;

import static com.payengine.payment.support.PaymentTestClient.asOperator;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@IntegrationTest
class OperatorProtectionIT {

    @Autowired
    private PaymentTestClient payments;

    @Autowired
    private FraudServiceStub fraud;

    @Autowired
    private PaymentDatabase database;

    private String held;

    @BeforeEach
    void holdPayment() {
        payments.reset();
        fraud.decide(FraudDecision.REVIEW);
        held = payments.pay("6000").id();
    }

    @AfterEach
    void reset() {
        payments.reset();
    }

    @ParameterizedTest
    @ValueSource(strings = {"approve", "reject", "retry-assessment", "recheck-ledger"})
    void everyActionNeedsValidCredentials(String action) {
        String path = "/internal/v1/reviews/" + held + "/" + action;
        String body = "{\"actionId\": \"" + UUID.randomUUID() + "\", \"reason\": \"Test\"}";

        payments.send(post(path), body).assertProblem(401, "OPERATOR_CREDENTIALS_REQUIRED");
        payments.send(post(path).header("Authorization", "Basic dGVzdDp0ZXN0"), body)
                .assertProblem(401, "OPERATOR_CREDENTIALS_REQUIRED");
        payments.send(post(path).header("X-Operator", "test-operator"), body)
                .assertProblem(401, "OPERATOR_CREDENTIALS_REQUIRED");
        payments.send(asOperator(post(path)).header("X-Forwarded-For", "203.0.113.7"), body)
                .assertProblem(403, "OPERATOR_ACCESS_LOCAL_ONLY");

        assertThat(payments.status(held)).isEqualTo("FRAUD_REVIEW");
        assertThat(actions()).isEmpty();
    }

    @Test
    void reviewsAreNotPublicEither() {
        payments.perform(get("/internal/v1/reviews")).assertProblem(401, "OPERATOR_CREDENTIALS_REQUIRED");
        payments.perform(get("/internal/v1/reviews/{id}", held)).assertProblem(401, "OPERATOR_CREDENTIALS_REQUIRED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"actionId\": \"5b0e8f3a-1c2d-4e5f-8a9b-0c1d2e3f4a5b\"}",
            "{\"actionId\": \"5b0e8f3a-1c2d-4e5f-8a9b-0c1d2e3f4a5b\", \"reason\": \"  \"}",
            "{\"reason\": \"Test\"}", "{\"actionId\": \"1\", \"reason\": \"Test\"}"})
    void actionNeedsAnIdAndAReason(String body) {
        payments.send(asOperator(post("/internal/v1/reviews/{id}/approve", held)), body)
                .assertProblem(400, "INVALID_PAYMENT_REQUEST");

        assertThat(payments.status(held)).isEqualTo("FRAUD_REVIEW");
    }

    /** The recorded name comes from the credentials, whatever else the request claims. */
    @Test
    void operatorCannotActInAnotherName() {
        String action = "{\"actionId\": \"" + UUID.randomUUID() + "\", \"reason\": \"Test\"";
        payments.send(asOperator(post("/internal/v1/reviews/{id}/reject", held)),
                action + ", \"operator\": \"mallory\"}").assertProblem(400, "INVALID_PAYMENT_REQUEST");

        Response response = payments.send(asOperator(post("/internal/v1/reviews/{id}/reject", held))
                .header("X-Operator", "mallory").header("X-User-Id", "mallory").param("operator", "mallory"),
                action + "}");

        assertThat(response.<String>get("$.action.operator")).isEqualTo("test-operator");
        assertThat(actions()).containsExactly("test-operator REJECT ACCEPTED");
    }

    @Test
    void conflictingActionsAreRefusedAndKept() {
        payments.review(held, "reject");

        payments.review(held, "approve").assertProblem(409, "REVIEW_NOT_PENDING");
        payments.review(held, "reject").assertProblem(409, "REVIEW_NOT_PENDING");

        assertThat(actions()).containsExactly("test-operator REJECT ACCEPTED", "test-operator APPROVE REFUSED",
                "test-operator REJECT REFUSED");
        assertThat(payments.status(held)).isEqualTo("REJECTED");
    }

    private List<String> actions() {
        return database.asOwner().queryForList("SELECT operator || ' ' || action_type || ' ' || outcome "
                + "FROM operator_actions WHERE payment_id = ? ORDER BY recorded_order", String.class,
                UUID.fromString(held));
    }
}
