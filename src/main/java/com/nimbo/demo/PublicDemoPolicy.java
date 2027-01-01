package com.nimbo.demo;

import com.nimbo.auth.AuthProperties;
import com.nimbo.security.SecurityProperties;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.Locale;

/** Fail closed if a release claims public mode but retains local-only security settings. */
@Component
public class PublicDemoPolicy {
    public PublicDemoPolicy(
            @Value("${nimbo.demo.public-mode:false}") boolean enabled,
            @Value("${server.servlet.session.cookie.secure:false}") boolean secureCookie,
            @Value("${server.servlet.session.cookie.http-only:false}") boolean httpOnly,
            @Value("${server.servlet.session.cookie.same-site:}") String sameSite,
            @Value("${server.servlet.session.cookie.domain:}") String cookieDomain,
            @Value("${server.servlet.session.tracking-modes:}") String trackingModes,
            @Value("${nimbo.simulation.test-fixtures:false}") boolean testFixtures,
            AuthProperties auth,
            SecurityProperties security) {
        if (!enabled) return;
        if (!secureCookie
                || !httpOnly
                || !"strict".equalsIgnoreCase(sameSite)
                || !cookieDomain.isBlank()
                || !"cookie".equalsIgnoreCase(trackingModes)
                || testFixtures
                || auth.bcryptStrength() < AuthProperties.DEFAULT_BCRYPT_STRENGTH
                || security.pinIterations() < SecurityProperties.DEFAULT_PIN_ITERATIONS) {
            throw new IllegalStateException(
                    "Public demo requires secure local-scope cookies, production hash cost and no"
                        + " test fixtures.");
        }
        SecurityProperties.WebAuthn webauthn = security.webauthn();
        if (!webauthn.enabled() || !validOrigin(webauthn)) {
            throw new IllegalStateException(
                    "Public demo requires one exact HTTPS origin matching the WebAuthn relying"
                        + " party.");
        }
    }

    static boolean validOrigin(SecurityProperties.WebAuthn settings) {
        if (settings.origins().size() != 1) return false;
        try {
            String origin = settings.origins().iterator().next();
            URI uri = URI.create(origin);
            String host = uri.getHost();
            // Require the canonical HTTPS origin on the default port and an actual domain (not
            // localhost or an IP).
            return host != null
                    && host.equals(host.toLowerCase(Locale.ROOT))
                    && host.matches(
                            "(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z][a-z0-9-]{1,62}")
                    && host.equals(settings.rpId())
                    && origin.equals("https://" + host);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
