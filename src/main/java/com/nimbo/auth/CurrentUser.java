package com.nimbo.auth;

import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Authenticated user of the current request. Without a valid sign-in, the JSON authentication entry
 * point returns 401.
 */
public final class CurrentUser {

    private CurrentUser() {}

    public static NimboUser require() {
        Authentication authentication =
                SecurityContextHolder.getContextHolderStrategy().getContext().getAuthentication();
        if (authentication != null
                && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof NimboUser user) {
            return user;
        }
        throw new AuthenticationCredentialsNotFoundException("Sign in to continue.");
    }
}
