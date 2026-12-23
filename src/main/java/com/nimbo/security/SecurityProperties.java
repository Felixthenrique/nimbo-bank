package com.nimbo.security;

import java.time.Duration;
import java.util.Set;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Parâmetros da confirmação de movimentações (prefixo {@code nimbo.security}).
 *
 * <p>Os padrões valem para a demonstração local. Os testes reduzem só as iterações do PBKDF2,
 * para não gastar minutos derivando hashes; o algoritmo e as regras são os mesmos.
 */
@ConfigurationProperties(prefix = "nimbo.security")
public record SecurityProperties(
        Integer pinIterations,
        Integer maxFailedAttempts,
        Duration lockDuration,
        Duration authorizationTtl,
        Duration challengeTtl,
        WebAuthn webauthn) {

    // OWASP (2023) recomenda 600 mil iterações para PBKDF2-HMAC-SHA256.
    public static final int DEFAULT_PIN_ITERATIONS = 600_000;

    public SecurityProperties {
        pinIterations = pinIterations == null ? DEFAULT_PIN_ITERATIONS : pinIterations;
        maxFailedAttempts = maxFailedAttempts == null ? 5 : maxFailedAttempts;
        lockDuration = lockDuration == null ? Duration.ofMinutes(5) : lockDuration;
        authorizationTtl = authorizationTtl == null ? Duration.ofMinutes(2) : authorizationTtl;
        challengeTtl = challengeTtl == null ? Duration.ofMinutes(2) : challengeTtl;
        webauthn = webauthn == null ? new WebAuthn(null, null, null, null) : webauthn;
        if (pinIterations < 1_000 || maxFailedAttempts < 1) {
            throw new IllegalArgumentException("nimbo.security: pin-iterations >= 1000 and max-failed-attempts >= 1.");
        }
    }

    /**
     * Relying Party do WebAuthn. O RP ID e as origens são comparados de forma exata pela
     * biblioteca da Yubico: sem curingas, sem porta diferente e sem subdomínio.
     */
    public record WebAuthn(Boolean enabled, String rpId, String rpName, Set<String> origins) {
        public WebAuthn {
            enabled = enabled == null || enabled;
            rpId = rpId == null || rpId.isBlank() ? "localhost" : rpId.strip();
            rpName = rpName == null || rpName.isBlank() ? "Nimbo (simulador)" : rpName.strip();
            origins = origins == null || origins.isEmpty() ? Set.of("http://localhost:5173") : Set.copyOf(origins);
        }
    }
}
