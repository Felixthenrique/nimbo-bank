package com.nimbo;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

// The test guard accepts only local databases whose names end in _test.
class TestDatabaseGuardTest {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "jdbc:postgresql://127.0.0.1:55432/nimbo_test",
                "jdbc:postgresql://localhost:55432/nimbo_test?sslmode=disable",
                "jdbc:postgresql://127.0.0.1/other_test"
            })
    void acceptsLocalTestDatabases(String url) {
        assertThat(TestDatabaseGuard.LOCAL_TEST_DATABASE.matcher(url).matches()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "jdbc:postgresql://127.0.0.1:55432/nimbo_demo",
                "jdbc:postgresql://127.0.0.1:5432/postgres",
                "jdbc:postgresql://db.example.com:5432/nimbo_test",
                "jdbc:postgresql://127.0.0.1.example.com/nimbo_test",
                "jdbc:postgresql://127.0.0.1:55432/nimbo_test_backup",
                "jdbc:h2:mem:nimbo_test"
            })
    void refusesAnythingElse(String url) {
        assertThat(TestDatabaseGuard.LOCAL_TEST_DATABASE.matcher(url).matches()).isFalse();
    }
}
