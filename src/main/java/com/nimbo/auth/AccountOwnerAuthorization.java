package com.nimbo.auth;

import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * Authorization rule for every {@code /accounts/{accountId}/**} route: only the authenticated owner
 * can access its account. Unknown accounts, accounts owned by another person, and malformed IDs
 * receive the same 403 response without revealing account existence. Anonymous callers receive 401
 * from the authentication entry point.
 */
final class AccountOwnerAuthorization implements AuthorizationManager<RequestAuthorizationContext> {

    static final String VARIABLE = "accountId";

    @Override
    public AuthorizationDecision authorize(
            Supplier<? extends Authentication> authentication,
            RequestAuthorizationContext context) {
        Authentication current = authentication.get();
        if (current == null
                || !current.isAuthenticated()
                || !(current.getPrincipal() instanceof NimboUser user)) {
            return new AuthorizationDecision(false);
        }
        return new AuthorizationDecision(owns(user, context.getVariables().get(VARIABLE)));
    }

    private static boolean owns(NimboUser user, String rawAccountId) {
        if (rawAccountId == null) {
            return false;
        }
        try {
            return user.accountId().equals(UUID.fromString(rawAccountId));
        } catch (IllegalArgumentException malformed) {
            return false;
        }
    }
}
