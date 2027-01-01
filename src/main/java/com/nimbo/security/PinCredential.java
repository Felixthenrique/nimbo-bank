package com.nimbo.security;

import com.nimbo.security.PinHasher.PinHash;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * Maps a {@code pin_credentials} row: PBKDF2 salt, iteration count, hash, failed-attempt counter,
 * and lock expiry. Persisting these fields prevents a server restart from allowing a new PIN or
 * clearing a lockout.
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
        // Required by JPA.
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
        // Neither the salt nor hash appears in logs.
        return "PinCredential[accountId="
                + accountId
                + ", failedAttempts="
                + failedAttempts
                + ", lockedUntil="
                + lockedUntil
                + "]";
    }
}
