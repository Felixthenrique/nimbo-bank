package com.nimbo.security;

import jakarta.servlet.http.HttpSession;

import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/** Fixed, session-bound PIN verification window for simulated catalog purchases only. */
@Component
class RecentPurchaseAccess {
    private static final String ATTRIBUTE = "nimbo.recentPurchaseAccess";
    private static final Duration WINDOW = Duration.ofMinutes(5);
    private final Clock clock;
    private final SessionScope scopes;
    private final PinService pins;

    RecentPurchaseAccess(Clock clock, SessionScope scopes, PinService pins) {
        this.clock = clock;
        this.scopes = scopes;
        this.pins = pins;
    }

    record Grant(UUID account, String scope, String pinVersion, Instant expiresAt) {}

    void grant(UUID account, String pinVersion) {
        HttpSession session = session();
        if (session == null || pinVersion == null) return;
        try {
            String scope = scopes.current();
            session.setAttribute(
                    ATTRIBUTE, new Grant(account, scope, pinVersion, clock.instant().plus(WINDOW)));
        } catch (IllegalStateException closedSession) {
            // A concurrent logout is never allowed to create a reusable window.
        }
    }

    Grant current(UUID account) {
        HttpSession session = session();
        if (session == null) return null;
        try {
            Object value = session.getAttribute(ATTRIBUTE);
            if (value instanceof Grant grant
                    && grant.account().equals(account)
                    && grant.scope().equals(scopes.current())
                    && clock.instant().isBefore(grant.expiresAt())
                    && grant.pinVersion().equals(pins.purchaseVersion(account))) {
                return grant;
            }
            session.removeAttribute(ATTRIBUTE);
            return null;
        } catch (IllegalStateException closedSession) {
            return null;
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
