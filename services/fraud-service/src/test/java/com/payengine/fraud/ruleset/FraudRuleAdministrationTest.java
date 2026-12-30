package com.payengine.fraud.ruleset;

import org.junit.jupiter.api.Test;

import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** Nobody logs in to this service, so changing rules must be switched on deliberately. */
class FraudRuleAdministrationTest {

    private final ApplicationContextRunner application = new ApplicationContextRunner()
            .withBean(FraudRuleService.class, () -> mock(FraudRuleService.class))
            .withUserConfiguration(FraudRuleAdministrationController.class);

    @Test
    void doesNotExistByDefault() {
        application.run(context -> assertThat(context).doesNotHaveBean(FraudRuleAdministrationController.class));
        application.withPropertyValues("spring.profiles.active=production").run(
                context -> assertThat(context).doesNotHaveBean(FraudRuleAdministrationController.class));
    }

    @Test
    void existsInTheLocalProfile() {
        application.withPropertyValues("spring.profiles.active=local").run(
                context -> assertThat(context).hasSingleBean(FraudRuleAdministrationController.class));
    }
}
