package com.payengine.reconciliation;

import org.junit.jupiter.api.Test;

import org.springframework.boot.builder.SpringApplicationBuilder;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A test that forgets to name its database, in Maven or in an IDE. The development database
 * has the default address of this service, and must not be used instead.
 */
class UnnamedDependenciesTest {

    @Test
    void serviceDoesNotFallBackToTheDevelopmentDatabase() {
        SpringApplicationBuilder service = new SpringApplicationBuilder(ReconciliationServiceApplication.class);

        assertThatThrownBy(() -> service.run("--server.port=0", "--RECONCILIATION_DB_PASSWORD=test",
                "--RECONCILIATION_DB_OWNER_PASSWORD=test").close())
                .hasStackTraceContaining("test-must-name-this-dependency.invalid");
    }
}
