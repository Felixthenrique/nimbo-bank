package com.nimbo.account;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.regex.Pattern;

/**
 * Simulated funding policy: each registration receives a randomly selected opening balance in
 * cents.
 */
@Component
final class SimulationFunds {
    public static final int MIN_INITIAL_CENTS = 50_000;
    public static final int MAX_INITIAL_CENTS = 3_000_000;

    private static final Pattern LOCAL_TEST_DATABASE =
            Pattern.compile(
                    "^jdbc:postgresql://(127\\.0\\.0\\.1|localhost)(:\\d+)?/[A-Za-z0-9_]*_test(\\?.*)?$");
    private final SecureRandom random = new SecureRandom();
    private final boolean testFixtures;

    public SimulationFunds(
            @Value("${nimbo.simulation.test-fixtures:false}") boolean testFixtures,
            @Value("${spring.datasource.url}") String databaseUrl) {
        if (testFixtures && !LOCAL_TEST_DATABASE.matcher(databaseUrl).matches()) {
            throw new IllegalStateException(
                    "Test fixtures require a local PostgreSQL database ending in _test.");
        }
        this.testFixtures = testFixtures;
    }

    public int initialBalanceCents() {
        // The upper bound of nextInt is exclusive; add one to include BRL 30,000.00.
        return testFixtures
                ? 0
                : MIN_INITIAL_CENTS + random.nextInt(MAX_INITIAL_CENTS - MIN_INITIAL_CENTS + 1);
    }

    public boolean allowsManualCredit() {
        return testFixtures;
    }
}
