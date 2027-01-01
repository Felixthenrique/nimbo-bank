package com.nimbo.auth;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * Maps a {@code user_logins} row: fictitious email, password hash, and the account owned by the
 * sign-in.
 */
@Entity
@Table(name = "user_logins")
public class UserLogin {

    @Id
    @Column(name = "user_id")
    private UUID userId;

    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    @Column(name = "email", nullable = false, updatable = false)
    private String email;

    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected UserLogin() {
        // Required by JPA.
    }

    UserLogin(UUID accountId, String email, String passwordHash, Instant createdAt) {
        this.userId = UUID.randomUUID();
        this.accountId = accountId;
        this.email = email;
        this.passwordHash = passwordHash;
        this.createdAt = createdAt;
    }

    public UUID getUserId() {
        return userId;
    }

    public UUID getAccountId() {
        return accountId;
    }

    public String getEmail() {
        return email;
    }

    String getPasswordHash() {
        return passwordHash;
    }

    @Override
    public String toString() {
        // Keep the hash out of logs and messages.
        return "UserLogin[userId=" + userId + ", accountId=" + accountId + "]";
    }
}
