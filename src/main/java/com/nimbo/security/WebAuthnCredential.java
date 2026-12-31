package com.nimbo.security;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Registered device: base64url credential ID, COSE public key, and latest accepted signature counter. The
 * public key is not secret; the private key never leaves the device.
 */
@Entity
@Table(name = "webauthn_credentials")
class WebAuthnCredential {

    @Id
    @Column(name = "credential_id")
    private String credentialId;

    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    @Column(name = "public_key_cose", nullable = false, updatable = false)
    private byte[] publicKeyCose;

    @Column(name = "signature_count", nullable = false)
    private long signatureCount;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected WebAuthnCredential() {
        // Required by JPA.
    }

    String credentialId() {
        return credentialId;
    }

    UUID accountId() {
        return accountId;
    }

    byte[] publicKeyCose() {
        return publicKeyCose;
    }

    long signatureCount() {
        return signatureCount;
    }

    Instant createdAt() {
        return createdAt;
    }
}
