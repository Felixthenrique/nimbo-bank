package com.nimbo.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.Set;

/**
 * Movement confirmation configuration with the {@code nimbo.security} prefix.
 *
 * <p>Defaults are intended for the local demonstration. Tests reduce only PBKDF2 iterations to keep
 * hash derivation fast; algorithms and rules are unchanged.
 */
@ConfigurationProperties(prefix = "nimbo.security")
public record SecurityProperties(
        Integer pinIterations,
        Integer maxFailedAttempts,
        Duration lockDuration,
        Duration authorizationTtl,
        Duration challengeTtl,
        WebAuthn webauthn) {

    // OWASP (2023) recommends 600,000 iterations for PBKDF2-HMAC-SHA256.
    public static final int DEFAULT_PIN_ITERATIONS = 600_000;

    public SecurityProperties {
        pinIterations = pinIterations == null ? DEFAULT_PIN_ITERATIONS : pinIterations;
        maxFailedAttempts = maxFailedAttempts == null ? 5 : maxFailedAttempts;
        lockDuration = lockDuration == null ? Duration.ofMinutes(5) : lockDuration;
        authorizationTtl = authorizationTtl == null ? Duration.ofMinutes(2) : authorizationTtl;
        challengeTtl = challengeTtl == null ? Duration.ofMinutes(2) : challengeTtl;
        webauthn = webauthn == null ? new WebAuthn(null, null, null, null) : webauthn;
        if (pinIterations < 1_000 || maxFailedAttempts < 1) {
            throw new IllegalArgumentException(
                    "nimbo.security: pin-iterations >= 1000 and max-failed-attempts >= 1.");
        }
    }

    /**
     * WebAuthn relying party settings. Yubico's library compares the RP ID and origins exactly: no
     * wildcards, alternate ports, or subdomains.
     */
    public record WebAuthn(Boolean enabled, String rpId, String rpName, Set<String> origins) {
        public WebAuthn {
            enabled = enabled == null || enabled;
            rpId = rpId == null || rpId.isBlank() ? "localhost" : rpId.strip();
            rpName = rpName == null || rpName.isBlank() ? "Nimbo (simulador)" : rpName.strip();
            origins =
                    origins == null || origins.isEmpty()
                            ? Set.of("http://localhost:5173")
                            : Set.copyOf(origins);
        }
    }
}
