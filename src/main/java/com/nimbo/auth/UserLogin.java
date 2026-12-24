package com.nimbo.auth;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Linha de {@code user_logins}: e-mail fictício, hash da senha e a conta de que o login é dono. */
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
        // Exigido pelo JPA.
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
        // O hash fica fora de logs e mensagens.
        return "UserLogin[userId=" + userId + ", accountId=" + accountId + "]";
    }
}
