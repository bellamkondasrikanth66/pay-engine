package com.payengine.reconciliation.operation;

import java.util.UUID;

import com.payengine.reconciliation.support.IntegrationTest;
import com.payengine.reconciliation.support.ReconciliationTestClient;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/** What the service does with the default setting, even with valid credentials. */
@IntegrationTest
@TestPropertySource(properties = "OPERATOR_MODE_ENABLED=false")
class OperatorModeDisabledIT {

    @Autowired
    private ReconciliationTestClient api;

    @Test
    void operatorFunctionsAreOffByDefaultAndReadingIsNot() {
        api.startRun("FULL").assertProblem(403, "OPERATOR_MODE_DISABLED");
        for (String action : new String[] {"investigation", "notes", "recheck", "acknowledgement"}) {
            api.act(UUID.randomUUID().toString(), action, UUID.randomUUID(), "Test", 0)
                    .assertProblem(403, "OPERATOR_MODE_DISABLED");
        }

        api.classify(UUID.randomUUID().toString(), UUID.randomUUID(), 0, UUID.randomUUID(), "Not allowed by default")
                .assertProblem(403, "OPERATOR_MODE_DISABLED");

        api.read("/runs").assertStatus(200);
        api.read("/summary").assertStatus(200);
    }
}
