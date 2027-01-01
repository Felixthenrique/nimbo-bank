package com.nimbo.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Login settings with the {@code nimbo.auth} prefix. Defaults are intended for the local
 * demonstration, not production.
 *
 * <p>Tests reduce only BCrypt cost and relax the per-client registration limit because the suite
 * creates hundreds of accounts from 127.0.0.1. The underlying rules remain the same.
 */
@ConfigurationProperties(prefix = "nimbo.auth")
public record AuthProperties(
        Integer bcryptStrength,
        Duration sessionTimeout,
        Integer maxFailedLogins,
        Duration loginLockDuration,
        Integer maxFailedLoginsPerClient,
        Integer maxRegistrationsPerClient,
        Duration registrationWindow,
        Integer maxTrackedKeys) {

    // BCrypt cost 12 means 2^12 rounds, taking a few hundred milliseconds per hash on a typical
    // machine.
    public static final int DEFAULT_BCRYPT_STRENGTH = 12;

    public AuthProperties {
        bcryptStrength = bcryptStrength == null ? DEFAULT_BCRYPT_STRENGTH : bcryptStrength;
        sessionTimeout = sessionTimeout == null ? Duration.ofMinutes(30) : sessionTimeout;
        maxFailedLogins = maxFailedLogins == null ? 5 : maxFailedLogins;
        loginLockDuration = loginLockDuration == null ? Duration.ofMinutes(15) : loginLockDuration;
        maxFailedLoginsPerClient = maxFailedLoginsPerClient == null ? 50 : maxFailedLoginsPerClient;
        maxRegistrationsPerClient =
                maxRegistrationsPerClient == null ? 20 : maxRegistrationsPerClient;
        registrationWindow = registrationWindow == null ? Duration.ofHours(1) : registrationWindow;
        maxTrackedKeys = maxTrackedKeys == null ? 10_000 : maxTrackedKeys;
        if (bcryptStrength < 4 || bcryptStrength > 31) {
            throw new IllegalArgumentException(
                    "nimbo.auth.bcrypt-strength must be between 4 and 31.");
        }
        if (maxFailedLogins < 1
                || maxFailedLoginsPerClient < 1
                || maxRegistrationsPerClient < 1
                || maxTrackedKeys < 100) {
            throw new IllegalArgumentException(
                    "nimbo.auth: limits must be positive (max-tracked-keys >= 100).");
        }
        if (sessionTimeout.isNegative() || sessionTimeout.isZero()) {
            throw new IllegalArgumentException("nimbo.auth.session-timeout must be positive.");
        }
    }
}
