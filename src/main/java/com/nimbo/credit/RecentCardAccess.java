package com.nimbo.credit;

import com.nimbo.credit.CreditModels.CardAccessStatus;
import com.nimbo.security.SessionScope;

import jakarta.servlet.http.HttpSession;

import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/** Fixed recent-verification window for viewing fictitious card details only. */
@Component
class RecentCardAccess {
    private static final String ATTRIBUTE = "nimbo.recentCardAccess";
    private static final Duration WINDOW = Duration.ofMinutes(5);
    private static final CardAccessStatus EXPIRED = new CardAccessStatus(null, 0);
    private final Clock clock;
    private final SessionScope scopes;

    RecentCardAccess(Clock clock, SessionScope scopes) {
        this.clock = clock;
        this.scopes = scopes;
    }

    private record Grant(UUID account, String scope, Instant expiresAt) {}

    CardAccessStatus grant(UUID account, String verifiedScope) {
        HttpSession session = session();
        if (session == null) return EXPIRED;
        try {
            if (!verifiedScope.equals(scopes.current())) return EXPIRED;
            Instant expiry = clock.instant().plus(WINDOW);
            session.setAttribute(ATTRIBUTE, new Grant(account, verifiedScope, expiry));
            return new CardAccessStatus(expiry, WINDOW.toSeconds());
        } catch (IllegalStateException closedSession) {
            return EXPIRED;
        }
    }

    CardAccessStatus status(UUID account) {
        HttpSession session = session();
        if (session == null) return EXPIRED;
        try {
            Object saved = session.getAttribute(ATTRIBUTE);
            if (saved instanceof Grant grant
                    && grant.account().equals(account)
                    && grant.scope().equals(scopes.current())
                    && clock.instant().isBefore(grant.expiresAt())) {
                long seconds =
                        Math.max(
                                1,
                                Duration.between(clock.instant(), grant.expiresAt())
                                        .plusMillis(999)
                                        .toSeconds());
                return new CardAccessStatus(grant.expiresAt(), seconds);
            }
            // A rotated login scope or expired grant is no longer valid. Logout destroys the
            // session.
            session.removeAttribute(ATTRIBUTE);
            return EXPIRED;
        } catch (IllegalStateException closedSession) {
            return EXPIRED;
        }
    }

    private HttpSession session() {
        if (RequestContextHolder.getRequestAttributes()
                instanceof ServletRequestAttributes request) {
            return request.getRequest().getSession(false);
        }
        return null;
    }
}
