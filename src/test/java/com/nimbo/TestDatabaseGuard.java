package com.nimbo;

import java.util.regex.Pattern;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.env.ConfigurableEnvironment;

/**
 * Trava de segurança dos testes: antes de qualquer conexão, confere se o banco configurado é local
 * (127.0.0.1 ou localhost) e se o nome termina em {@code _test}. Assim o Flyway e os testes nunca
 * gravam no banco de demonstração nem em outro PostgreSQL da máquina.
 *
 * <p>Registrado em {@code src/test/resources/META-INF/spring.factories}; só existe no classpath de teste.
 */
public class TestDatabaseGuard implements EnvironmentPostProcessor {

    static final Pattern LOCAL_TEST_DATABASE = Pattern.compile(
            "^jdbc:postgresql://(127\\.0\\.0\\.1|localhost)(:\\d+)?/[A-Za-z0-9_]*_test(\\?.*)?$");

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String url;
        try {
            url = environment.getProperty("spring.datasource.url");
        } catch (IllegalArgumentException missing) {
            url = null;
        }
        if (url == null || url.isBlank()) {
            throw new IllegalStateException("Tests need NIMBO_DB_URL, NIMBO_DB_USER and NIMBO_DB_PASSWORD pointing to "
                    + "a local PostgreSQL test database (see README, \"Running the tests\").");
        }
        if (!LOCAL_TEST_DATABASE.matcher(url).matches()) {
            // A URL não é impressa inteira: pode trazer parâmetros com credenciais.
            throw new IllegalStateException("Refusing to run tests against a non-test database. NIMBO_DB_URL must "
                    + "be jdbc:postgresql://127.0.0.1:<port>/<name>_test (local host, name ending in _test).");
        }
    }
}
