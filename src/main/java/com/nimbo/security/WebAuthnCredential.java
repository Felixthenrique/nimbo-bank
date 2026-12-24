package com.nimbo.security;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Aparelho cadastrado: ID da credencial (base64url), chave pública COSE e o último contador de
 * assinaturas aceito. A chave pública não é segredo; a privada nunca sai do aparelho.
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
        // Exigido pelo JPA.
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
