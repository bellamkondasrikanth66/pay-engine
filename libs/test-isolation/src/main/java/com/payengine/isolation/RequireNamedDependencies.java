package com.payengine.isolation;

import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;

/**
 * Replaces every default address on this computer, where the development database, broker and
 * services run. A test that does not name one of them gets an address that cannot exist, so
 * its application fails or stays offline instead of silently using the real one.
 *
 * <p>Finds the defaults in the configuration files itself, so a new setting needs no change here.
 */
class RequireNamedDependencies implements EnvironmentPostProcessor, Ordered {

    /** {@code .invalid} is reserved for names that never exist (RFC 6761). */
    static final String UNNAMED_HOST = "test-must-name-this-dependency.invalid";

    private static final Pattern THIS_COMPUTER = Pattern.compile("localhost|127\\.0\\.0\\.1|\\[::1]",
            Pattern.CASE_INSENSITIVE);

    /** For example {@code ${KAFKA_BOOTSTRAP_SERVERS:localhost:9092}}. */
    private static final Pattern VARIABLE_WITH_DEFAULT = Pattern.compile("\\$\\{([^:${}]+):([^${}]*)}");

    /** Spring Boot's own defaults, for an application that does not configure them. */
    private static final String KAFKA = "spring.kafka.bootstrap-servers";

    private static final String REDIS = "spring.data.redis.host";

    /** Where an application listens. This is not something that it depends on. */
    private static final String OWN_ADDRESS = "server.address";

    /** Services do not start without a secret for each of their callers. */
    private static final String SERVICE_SECRET = "_SERVICE_SECRET";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        Map<String, Object> replacements = new TreeMap<>();
        replacements.put(KAFKA, UNNAMED_HOST + ":9092");
        replacements.put(REDIS, UNNAMED_HOST);
        for (PropertySource<?> source : environment.getPropertySources()) {
            if (source.getName().startsWith("Config resource")
                    && source instanceof EnumerablePropertySource<?> file) {
                for (String property : file.getPropertyNames()) {
                    if (!property.equals(OWN_ADDRESS)) {
                        replaceDefaults(property, String.valueOf(file.getProperty(property)), replacements);
                    }
                }
            }
        }
        // Tests call the services directly. Those about the protection turn this off.
        replacements.put("LOCAL_DEVELOPMENT_ACCESS", "true");
        // The weakest source of all: whatever a test names itself wins.
        environment.getPropertySources().addLast(new MapPropertySource("testIsolation", replacements));
    }

    private static void replaceDefaults(String property, String value, Map<String, Object> replacements) {
        Matcher variable = VARIABLE_WITH_DEFAULT.matcher(value);
        StringBuilder rest = new StringBuilder();
        while (variable.find()) {
            variable.appendReplacement(rest, "");
            if (variable.group(1).endsWith(SERVICE_SECRET)) {
                replacements.put(variable.group(1), "test-only-0123456789-" + variable.group(1));
            }
            if (THIS_COMPUTER.matcher(variable.group(2)).find()) {
                replacements.put(variable.group(1),
                        THIS_COMPUTER.matcher(variable.group(2)).replaceAll(UNNAMED_HOST));
            }
        }
        variable.appendTail(rest);
        if (THIS_COMPUTER.matcher(rest).find()) {
            throw new IllegalStateException("The setting " + property + " always refers to this computer, so tests "
                    + "cannot be kept away from it. Use a variable with a default instead.");
        }
    }

    /** Right after the configuration files were read. */
    @Override
    public int getOrder() {
        return ConfigDataEnvironmentPostProcessor.ORDER + 1;
    }
}
