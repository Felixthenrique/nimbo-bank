package com.nimbo.security;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.util.UUID;

/** Account WebAuthn user handle: 32 random bytes without personal data. */
@Entity
@Table(name = "webauthn_user_handles")
class WebAuthnUserHandle {

    @Id
    @Column(name = "account_id")
    private UUID accountId;

    @Column(name = "user_handle", nullable = false, updatable = false)
    private byte[] userHandle;

    protected WebAuthnUserHandle() {
        // Required by JPA.
    }

    UUID accountId() {
        return accountId;
    }

    byte[] userHandle() {
        return userHandle;
    }
}
