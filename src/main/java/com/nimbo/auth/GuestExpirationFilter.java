package com.nimbo.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Clock;

/**
 * Absolute expiry is enforced on the server before CSRF/authorization; activity cannot extend a
 * guest session.
 */
final class GuestExpirationFilter extends OncePerRequestFilter {
    private final Clock clock;

    GuestExpirationFilter(Clock clock) {
        this.clock = clock;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null
                && authentication.getPrincipal() instanceof NimboUser user
                && user.guestExpiresAt() != null
                && !clock.instant().isBefore(user.guestExpiresAt())) {
            var session = request.getSession(false);
            if (session != null) {
                try {
                    session.invalidate();
                } catch (IllegalStateException alreadyInvalid) {
                    /* concurrent expiry */
                }
            }
            SecurityContextHolder.clearContext();
            if (!("GET".equals(request.getMethod())
                    && (request.getContextPath() + "/auth/csrf").equals(request.getRequestURI()))) {
                WebSecurityConfig.writeProblem(
                        response,
                        HttpStatus.UNAUTHORIZED,
                        "GUEST_SESSION_EXPIRED",
                        "The temporary demonstration has expired. Start another demonstration to"
                            + " continue.");
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
