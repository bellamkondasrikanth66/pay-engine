package com.payengine.isolation;

import java.util.Map;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.support.SystemEnvironmentPropertySourceEnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

/**
 * Hides the environment variables of the shell or IDE from every application that a test
 * starts. With the development settings of {@code .env} among them, the application would
 * otherwise use the development database and broker.
 *
 * <p>Tests configure an application with properties, arguments and container connections, which
 * stay as they are. Testcontainers reads its own variables directly and is not affected either.
 */
class IgnoreInheritedEnvironment implements EnvironmentPostProcessor, Ordered {

    private static final String SOURCE = StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        MutablePropertySources sources = environment.getPropertySources();
        if (sources.contains(SOURCE)) {
            // Stays in place, because Spring orders other sources relative to it.
            sources.replace(SOURCE, new SystemEnvironmentPropertySource(SOURCE, Map.of()));
        }
    }

    /** Before anything reads a variable, such as the name of a profile or a configuration file. */
    @Override
    public int getOrder() {
        return SystemEnvironmentPropertySourceEnvironmentPostProcessor.DEFAULT_ORDER - 1;
    }
}
