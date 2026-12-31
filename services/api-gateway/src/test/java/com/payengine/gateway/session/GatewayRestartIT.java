package com.payengine.gateway.session;

import java.util.UUID;

import com.payengine.gateway.support.Downstream;
import com.payengine.gateway.support.Registry;
import com.payengine.gateway.support.TestGateway;
import com.payengine.gateway.support.TestRedis;
import com.payengine.gateway.support.Visitor;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class GatewayRestartIT {

    private final TestRedis redis = TestRedis.shared();

    private final Downstream downstream = Downstream.shared();

    /** Another gateway that runs at the same time would know it as well. */
    @Test
    void sessionSurvivesARestart() {
        Visitor visitor;
        try (TestGateway gateway = TestGateway.start(redis, downstream, "--LOCAL_DEVELOPMENT_ACCESS=false")) {
            visitor = Visitor.with(gateway, new Registry(downstream), UUID.randomUUID());
        }
        try (TestGateway restarted = TestGateway.start(redis, downstream, "--LOCAL_DEVELOPMENT_ACCESS=false")) {
            Visitor same = visitor.at(restarted);
            assertThat(same.pay().status()).isEqualTo(200);
            assertThat(same.send("DELETE", Visitor.CURRENT, null).status()).isEqualTo(204);
            same.pay().assertProblem(401, "SESSION_REQUIRED");
        }
    }
}
