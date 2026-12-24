package com.nimbo.auth;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Parâmetros do login (prefixo {@code nimbo.auth}). Os padrões valem para a demonstração local;
 * nada aqui é configuração de produção.
 *
 * <p>Os testes baixam só o custo do BCrypt e afrouxam o limite de cadastros por cliente (a suíte
 * cria centenas de contas a partir de 127.0.0.1); as regras são as mesmas.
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

    // Custo 12 do BCrypt: 2^12 rodadas, algumas centenas de ms por hash numa máquina comum.
    public static final int DEFAULT_BCRYPT_STRENGTH = 12;

    public AuthProperties {
        bcryptStrength = bcryptStrength == null ? DEFAULT_BCRYPT_STRENGTH : bcryptStrength;
        sessionTimeout = sessionTimeout == null ? Duration.ofMinutes(30) : sessionTimeout;
        maxFailedLogins = maxFailedLogins == null ? 5 : maxFailedLogins;
        loginLockDuration = loginLockDuration == null ? Duration.ofMinutes(15) : loginLockDuration;
        maxFailedLoginsPerClient = maxFailedLoginsPerClient == null ? 50 : maxFailedLoginsPerClient;
        maxRegistrationsPerClient = maxRegistrationsPerClient == null ? 20 : maxRegistrationsPerClient;
        registrationWindow = registrationWindow == null ? Duration.ofHours(1) : registrationWindow;
        maxTrackedKeys = maxTrackedKeys == null ? 10_000 : maxTrackedKeys;
        if (bcryptStrength < 4 || bcryptStrength > 31) {
            throw new IllegalArgumentException("nimbo.auth.bcrypt-strength must be between 4 and 31.");
        }
        if (maxFailedLogins < 1 || maxFailedLoginsPerClient < 1 || maxRegistrationsPerClient < 1
                || maxTrackedKeys < 100) {
            throw new IllegalArgumentException("nimbo.auth: limits must be positive (max-tracked-keys >= 100).");
        }
        if (sessionTimeout.isNegative() || sessionTimeout.isZero()) {
            throw new IllegalArgumentException("nimbo.auth.session-timeout must be positive.");
        }
    }
}
