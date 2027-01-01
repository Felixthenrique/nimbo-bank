package com.nimbo.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;

import java.util.function.Supplier;

/**
 * Uses Spring Security's default BREACH protection (a fresh masked token per response) but reads
 * tokens exclusively from the header. The default also accepts the {@code _csrf} parameter in the
 * URL; the JSON API does not need this, so tokens cannot leak through URLs or access logs.
 */
final class HeaderOnlyCsrfTokenRequestHandler implements CsrfTokenRequestHandler {

    private final XorCsrfTokenRequestAttributeHandler delegate =
            new XorCsrfTokenRequestAttributeHandler();

    @Override
    public void handle(
            HttpServletRequest request,
            HttpServletResponse response,
            Supplier<CsrfToken> csrfToken) {
        delegate.handle(request, response, csrfToken);
    }

    @Override
    public String resolveCsrfTokenValue(HttpServletRequest request, CsrfToken csrfToken) {
        if (request.getHeader(csrfToken.getHeaderName()) == null) {
            return null;
        }
        // When the header is present, the default resolver reads it before the parameter and
        // unmasks the token.
        return delegate.resolveCsrfTokenValue(request, csrfToken);
    }
}
