package com.nimbo;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;

import java.util.regex.Pattern;

/**
 * Test database safety guard: before connecting, verify that the configured database host is local
 * (127.0.0.1 or localhost) and its name ends in {@code _test}. This prevents Flyway and the test
 * suite from writing to the application database or another PostgreSQL database on the machine.
 *
 * <p>Registered in {@code src/test/resources/META-INF/spring.factories} and available only on the
 * test classpath.
 */
public class TestDatabaseGuard implements EnvironmentPostProcessor {

    static final Pattern LOCAL_TEST_DATABASE =
            Pattern.compile(
                    "^jdbc:postgresql://(127\\.0\\.0\\.1|localhost)(:\\d+)?/[A-Za-z0-9_]*_test(\\?.*)?$");

    @Override
    public void postProcessEnvironment(
            ConfigurableEnvironment environment, SpringApplication application) {
        String url;
        try {
            url = environment.getProperty("spring.datasource.url");
        } catch (IllegalArgumentException missing) {
            url = null;
        }
        if (url == null || url.isBlank()) {
            throw new IllegalStateException(
                    "Tests need NIMBO_DB_URL, NIMBO_DB_USER and NIMBO_DB_PASSWORD pointing to a"
                        + " local PostgreSQL test database (see README, \"Running the tests\").");
        }
        if (!LOCAL_TEST_DATABASE.matcher(url).matches()) {
            // Do not print the full URL because its parameters may contain credentials.
            throw new IllegalStateException(
                    "Refusing to run tests against a non-test database. NIMBO_DB_URL must be"
                        + " jdbc:postgresql://127.0.0.1:<port>/<name>_test (local host, name ending"
                        + " in _test).");
        }
    }
}
