package com.nimbo.auth;

import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/** Usuário logado na requisição atual. Sem login válido, vira 401 pelo ponto de entrada JSON. */
public final class CurrentUser {

    private CurrentUser() {
    }

    public static NimboUser require() {
        Authentication authentication = SecurityContextHolder.getContextHolderStrategy().getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof NimboUser user) {
            return user;
        }
        throw new AuthenticationCredentialsNotFoundException("Sign in to continue.");
    }
}
