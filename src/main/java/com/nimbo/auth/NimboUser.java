package com.nimbo.auth;

import org.springframework.security.core.CredentialsContainer;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.io.Serial;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Authenticated user held in the session. Stores only what authorization requires: the sign-in and
 * the account it owns. The password hash is erased after authentication.
 */
public final class NimboUser implements UserDetails, CredentialsContainer {

    @Serial private static final long serialVersionUID = 1L;

    private static final List<GrantedAuthority> AUTHORITIES =
            List.of(new SimpleGrantedAuthority("ROLE_ACCOUNT_OWNER"));

    private final UUID userId;
    private final UUID accountId;
    private final String email;
    private String passwordHash;
    private final Instant guestExpiresAt;

    NimboUser(UUID userId, UUID accountId, String email, String passwordHash) {
        this(userId, accountId, email, passwordHash, null);
    }

    private NimboUser(
            UUID userId,
            UUID accountId,
            String email,
            String passwordHash,
            Instant guestExpiresAt) {
        this.userId = userId;
        this.accountId = accountId;
        this.email = email;
        this.passwordHash = passwordHash;
        this.guestExpiresAt = guestExpiresAt;
    }

    static NimboUser of(UserLogin login) {
        return new NimboUser(
                login.getUserId(), login.getAccountId(), login.getEmail(), login.getPasswordHash());
    }

    static NimboUser guest(UUID accountId, Instant expiresAt) {
        // This identifier is never inserted into user_logins and cannot be used for sign-in.
        return new NimboUser(
                accountId,
                accountId,
                "guest." + accountId.toString().replace("-", "") + "@nimbo.test",
                null,
                expiresAt);
    }

    public Instant guestExpiresAt() {
        return guestExpiresAt;
    }

    public UUID userId() {
        return userId;
    }

    /** The sole account this session may read or modify. */
    public UUID accountId() {
        return accountId;
    }

    public String email() {
        return email;
    }

    @Override
    public String getUsername() {
        return email;
    }

    @Override
    public String getPassword() {
        return passwordHash;
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return AUTHORITIES;
    }

    @Override
    public void eraseCredentials() {
        passwordHash = null;
    }

    @Override
    public String toString() {
        return "NimboUser[userId=" + userId + ", accountId=" + accountId + "]";
    }
}
