package com.nimbo.auth;

import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;

/**
 * Regra de toda rota {@code /accounts/{accountId}/**}: só passa quem está logado como dono dessa
 * conta. Conta inexistente, de outra pessoa ou ID malformado recebem a mesma recusa (403), sem
 * revelar se a conta existe. Anônimo cai no 401 do ponto de entrada.
 */
final class AccountOwnerAuthorization implements AuthorizationManager<RequestAuthorizationContext> {

    static final String VARIABLE = "accountId";

    @Override
    @SuppressWarnings("deprecation") // 6.5 ainda exige check(); authorize() delega para ele.
    public AuthorizationDecision check(Supplier<Authentication> authentication, RequestAuthorizationContext context) {
        Authentication current = authentication.get();
        if (current == null || !current.isAuthenticated() || !(current.getPrincipal() instanceof NimboUser user)) {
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
