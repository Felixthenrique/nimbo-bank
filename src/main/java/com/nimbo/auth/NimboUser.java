package com.nimbo.auth;

import java.io.Serial;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.security.core.CredentialsContainer;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

/**
 * Usuário autenticado guardado na sessão. Carrega só o necessário para autorizar: o login e a
 * conta de que ele é dono. O hash da senha é apagado logo depois da autenticação.
 */
public final class NimboUser implements UserDetails, CredentialsContainer {

    @Serial
    private static final long serialVersionUID = 1L;

    private static final List<GrantedAuthority> AUTHORITIES = List.of(new SimpleGrantedAuthority("ROLE_ACCOUNT_OWNER"));

    private final UUID userId;
    private final UUID accountId;
    private final String email;
    private String passwordHash;

    NimboUser(UUID userId, UUID accountId, String email, String passwordHash) {
        this.userId = userId;
        this.accountId = accountId;
        this.email = email;
        this.passwordHash = passwordHash;
    }

    static NimboUser of(UserLogin login) {
        return new NimboUser(login.getUserId(), login.getAccountId(), login.getEmail(), login.getPasswordHash());
    }

    public UUID userId() {
        return userId;
    }

    /** A única conta que esta sessão pode ler ou movimentar. */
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
