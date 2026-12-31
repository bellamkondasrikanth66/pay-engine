package com.payengine.reconciliation.operation;

import java.time.Duration;
import java.util.UUID;

import com.payengine.reconciliation.projection.Subject;
import com.payengine.reconciliation.support.IntegrationTest;
import com.payengine.reconciliation.support.MutableClock;
import com.payengine.reconciliation.support.ReconciliationDatabase;
import com.payengine.reconciliation.support.ReconciliationTestClient;
import com.payengine.reconciliation.support.SourceStub;
import com.payengine.reconciliation.support.TestPayment;
import com.payengine.reconciliation.verification.Verifier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;

import static com.payengine.reconciliation.support.ReconciliationTestClient.asOperator;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@IntegrationTest
class OperatorProtectionIT {

    @Autowired
    private ReconciliationTestClient api;

    @Autowired
    private Verifier verifier;

    @Autowired
    private SourceStub sources;

    @Autowired
    private ReconciliationDatabase database;

    @Autowired
    private MutableClock clock;

    private String caseId;

    @BeforeEach
    void openCase() {
        sources.reset();
        database.clear();
        TestPayment payment = TestPayment.completed("200.00", clock.instant().minus(Duration.ofDays(1)));
        sources.put(payment.snapshot());
        verifier.verify(Subject.payment(payment.id));
        caseId = api.read("/cases").get("$.content[0].id");
    }

    @ParameterizedTest
    @ValueSource(strings = {"runs", "cases/{id}/investigation", "cases/{id}/notes", "cases/{id}/recheck",
            "cases/{id}/acknowledgement", "cases/{id}/test-artifact"})
    void everyChangeNeedsValidCredentialsFromThisComputer(String action) {
        String path = "/api/v1/reconciliation/" + action.replace("{id}", caseId);
        String body = "{\"actionId\": \"" + UUID.randomUUID() + "\", \"reason\": \"Test\"}";

        api.send(post(path), body).assertProblem(401, "OPERATOR_CREDENTIALS_REQUIRED");
        api.send(post(path).header("Authorization", "Basic dGVzdDp0ZXN0"), body)
                .assertProblem(401, "OPERATOR_CREDENTIALS_REQUIRED");
        api.send(post(path).header("X-Operator", "test-operator"), body)
                .assertProblem(401, "OPERATOR_CREDENTIALS_REQUIRED");
        // This is what a gateway would add.
        api.send(asOperator(post(path)).header("X-Forwarded-For", "203.0.113.7"), body)
                .assertProblem(403, "OPERATOR_ACCESS_LOCAL_ONLY");

        assertThat(database.count("operator_actions", "TRUE")).isZero();
        assertThat(database.count("reconciliation_runs", "TRUE")).isZero();
        assertThat(database.count("case_history", "TRUE")).isOne();
    }

    @ParameterizedTest
    @ValueSource(strings = {"investigation", "notes", "recheck", "acknowledgement", "test-artifact"})
    void everyChangeNeedsAReason(String action) {
        for (String reason : new String[] {"", ", \"reason\": \"  \"", ", \"reason\": \"a\\nb\"",
                ", \"reason\": \"" + "x".repeat(256) + "\"", ", \"reason\": \"x\", \"operator\": \"mallory\""}) {
            api.send(asOperator(post("/api/v1/reconciliation/cases/{id}/" + action, caseId)),
                    "{\"actionId\": \"" + UUID.randomUUID() + "\"" + reason + "}")
                    .assertProblem(400, "INVALID_RECONCILIATION_REQUEST");
        }

        assertThat(database.count("operator_actions", "TRUE")).isZero();
    }
}
