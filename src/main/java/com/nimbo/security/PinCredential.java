package com.nimbo.security;

import java.time.Instant;
import java.util.UUID;

import com.nimbo.security.PinHasher.PinHash;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Linha da tabela {@code pin_credentials}: salt, iterações e hash PBKDF2 do PIN, mais o contador de
 * tentativas falhas e o fim do bloqueio. Tudo gravado, para que reiniciar o servidor não libere um
 * PIN novo nem zere o bloqueio.
 */
@Entity
@Table(name = "pin_credentials")
class PinCredential {

    @Id
    @Column(name = "account_id")
    private UUID accountId;

    @Column(name = "salt", nullable = false)
    private byte[] salt;

    @Column(name = "iterations", nullable = false)
    private int iterations;

    @Column(name = "pin_hash", nullable = false)
    private byte[] hash;

    @Column(name = "failed_attempts", nullable = false)
    private int failedAttempts;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    protected PinCredential() {
        // Exigido pelo JPA.
    }

    PinHash pin() {
        return new PinHash(salt, iterations, hash);
    }

    void replacePin(PinHash pin) {
        this.salt = pin.salt();
        this.iterations = pin.iterations();
        this.hash = pin.hash();
    }

    int failedAttempts() {
        return failedAttempts;
    }

    void failedAttempts(int failedAttempts) {
        this.failedAttempts = failedAttempts;
    }

    Instant lockedUntil() {
        return lockedUntil;
    }

    void lockedUntil(Instant lockedUntil) {
        this.lockedUntil = lockedUntil;
    }

    @Override
    public String toString() {
        // Nem o hash nem o salt aparecem em logs.
        return "PinCredential[accountId=" + accountId + ", failedAttempts=" + failedAttempts
                + ", lockedUntil=" + lockedUntil + "]";
    }
}
