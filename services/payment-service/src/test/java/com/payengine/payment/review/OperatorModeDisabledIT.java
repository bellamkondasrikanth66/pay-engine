package com.payengine.payment.review;

import com.payengine.payment.client.FraudDecision;
import com.payengine.payment.support.FraudServiceStub;
import com.payengine.payment.support.IntegrationTest;
import com.payengine.payment.support.PaymentTestClient;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/** What a service does with the default setting, even with valid credentials. */
@IntegrationTest
@TestPropertySource(properties = "OPERATOR_MODE_ENABLED=false")
class OperatorModeDisabledIT {

    @Autowired
    private PaymentTestClient payments;

    @Autowired
    private FraudServiceStub fraud;

    @Test
    void operatorFunctionsAreOffByDefault() {
        fraud.decide(FraudDecision.REVIEW);
        String held = payments.pay("6000").id();

        for (String action : new String[] {"approve", "reject", "retry-assessment", "recheck-ledger"}) {
            payments.review(held, action).assertProblem(403, "OPERATOR_MODE_DISABLED");
        }
        payments.readReview("").assertProblem(403, "OPERATOR_MODE_DISABLED");
        assertThat(payments.status(held)).isEqualTo("FRAUD_REVIEW");
    }
}
