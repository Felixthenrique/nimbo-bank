package com.nimbo.security;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** User handle WebAuthn da conta: 32 bytes aleatórios, sem nenhum dado pessoal. */
@Entity
@Table(name = "webauthn_user_handles")
class WebAuthnUserHandle {

    @Id
    @Column(name = "account_id")
    private UUID accountId;

    @Column(name = "user_handle", nullable = false, updatable = false)
    private byte[] userHandle;

    protected WebAuthnUserHandle() {
        // Exigido pelo JPA.
    }

    UUID accountId() {
        return accountId;
    }

    byte[] userHandle() {
        return userHandle;
    }
}
