package com.nimbo.auth;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.authentication.session.CompositeSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;

import java.io.IOException;
import java.time.Clock;
import java.util.List;
import java.util.Map;

/**
 * Session-based authentication with Spring Security.
 *
 * <ul>
 *   <li>Route and verb allowlist with {@code denyAll} for anything else, including trailing slashes
 *       and unsupported methods. Only CSRF, registration, login, and logout routes are public.
 *   <li>Account routes require the session to own the path account ({@link
 *       AccountOwnerAuthorization}); {@code POST /transfers} checks the source in the controller.
 *   <li>Server-side sessions with HttpOnly and SameSite=Strict cookies. Session IDs rotate on login
 *       and registration to prevent fixation; logout invalidates the session.
 *   <li>CSRF protection covers all mutations, including login, registration, and logout. The
 *       frontend retrieves a session token from {@code GET /auth/csrf} and supplies {@code
 *       X-CSRF-TOKEN}.
 *   <li>JSON errors: 401 for unauthenticated requests, 403 for invalid CSRF or another account.
 * </ul>
 */
@Configuration
@EnableConfigurationProperties(AuthProperties.class)
class WebSecurityConfig {

    @Bean
    SecurityFilterChain apiSecurity(
            HttpSecurity http,
            CsrfTokenRepository csrfTokens,
            SecurityContextRepository contexts,
            Clock clock,
            @Value("${server.servlet.session.cookie.name:NIMBO_SESSION}") String sessionCookie)
            throws Exception {
        AccountOwnerAuthorization owner = new AccountOwnerAuthorization();
        String account = "/accounts/{accountId}";
        http.authorizeHttpRequests(
                        requests ->
                                requests
                                        // Allow internal container error dispatches; their content
                                        // remains protected by the rules below.
                                        .dispatcherTypeMatchers(DispatcherType.ERROR)
                                        .permitAll()
                                        // Public routes: only those needed to sign in.
                                        .requestMatchers(HttpMethod.GET, "/auth/csrf")
                                        .permitAll()
                                        .requestMatchers(
                                                HttpMethod.POST,
                                                "/auth/register",
                                                "/auth/guest",
                                                "/auth/login",
                                                "/auth/logout")
                                        .permitAll()
                                        // Authenticated routes without an account in the path.
                                        // /transfers checks its source in the controller;
                                        // POST /accounts always returns 410.
                                        .requestMatchers(HttpMethod.GET, "/auth/me")
                                        .authenticated()
                                        .requestMatchers(
                                                HttpMethod.POST,
                                                "/accounts",
                                                "/transfers",
                                                "/pix/demo-recipients")
                                        .authenticated()
                                        // Explicit account routes: only the path account owner may
                                        // access them.
                                        .requestMatchers(
                                                HttpMethod.GET,
                                                account,
                                                account + "/statement",
                                                account + "/statement/page",
                                                account + "/movements/{requestId}",
                                                account + "/pix-keys",
                                                account + "/pix/recipient",
                                                account + "/security")
                                        .access(owner)
                                        .requestMatchers(
                                                HttpMethod.POST,
                                                account + "/deposits",
                                                account + "/withdrawals",
                                                account + "/pix-keys",
                                                account + "/pix-keys/random",
                                                account + "/pix/transfers",
                                                account + "/security/pin",
                                                account + "/security/pin/verification",
                                                account + "/security/authorizations",
                                                account + "/security/purchase-authorizations",
                                                account + "/security/webauthn/registration-options",
                                                account + "/security/webauthn/registrations",
                                                account
                                                        + "/security/webauthn/authentication-options",
                                                account + "/security/webauthn/authorizations",
                                                account + "/security/webauthn/credentials/removal")
                                        .access(owner)
                                        .requestMatchers(HttpMethod.GET, account + "/reserve")
                                        .access(owner)
                                        .requestMatchers(
                                                HttpMethod.POST,
                                                account + "/reserve/saves",
                                                account + "/reserve/redemptions")
                                        .access(owner)
                                        .requestMatchers(
                                                HttpMethod.GET,
                                                account + "/credit",
                                                account + "/credit/card",
                                                account + "/credit/card/access",
                                                account + "/credit/card/catalog",
                                                account + "/credit/card/invoices",
                                                account + "/credit/card/anticipation",
                                                account + "/credit/loans")
                                        .access(owner)
                                        .requestMatchers(
                                                HttpMethod.POST,
                                                account + "/credit/card",
                                                account + "/credit/card/details",
                                                account + "/credit/card/lock",
                                                account + "/credit/card/purchases",
                                                account + "/credit/card/invoices/{month}/payments",
                                                account + "/credit/card/anticipation/quote",
                                                account + "/credit/card/anticipation/payments",
                                                account + "/credit/loans/quote",
                                                account + "/credit/loans",
                                                account
                                                        + "/credit/loans/{loanId}/installments/{number}/payments")
                                        .access(owner)
                                        .requestMatchers(HttpMethod.PUT, account + "/security/pin")
                                        .access(owner)
                                        .requestMatchers(
                                                HttpMethod.DELETE, account + "/pix-keys/{keyId}")
                                        .access(owner)
                                        // Deny all other routes or methods: 401 when anonymous, 403
                                        // when authenticated.
                                        .anyRequest()
                                        .denyAll())
                .securityContext(context -> context.securityContextRepository(contexts))
                .sessionManagement(
                        session ->
                                session.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED)
                                        .sessionFixation(fixation -> fixation.changeSessionId()))
                .addFilterBefore(new GuestExpirationFilter(clock), CsrfFilter.class)
                .csrf(
                        csrf ->
                                csrf.csrfTokenRepository(csrfTokens)
                                        .csrfTokenRequestHandler(
                                                new HeaderOnlyCsrfTokenRequestHandler()))
                .logout(
                        logout ->
                                logout.logoutUrl("/auth/logout")
                                        .invalidateHttpSession(true)
                                        .clearAuthentication(true)
                                        .deleteCookies(sessionCookie)
                                        .logoutSuccessHandler(
                                                new HttpStatusReturningLogoutSuccessHandler(
                                                        HttpStatus.NO_CONTENT)))
                .exceptionHandling(
                        errors ->
                                errors.authenticationEntryPoint(jsonUnauthorized())
                                        .accessDeniedHandler(jsonForbidden()))
                .headers(
                        headers ->
                                headers
                                        // Default headers already include Cache-Control: no-store
                                        // and X-Content-Type-Options: nosniff.
                                        .referrerPolicy(
                                                referrer ->
                                                        referrer.policy(ReferrerPolicy.NO_REFERRER))
                                        .frameOptions(frame -> frame.deny()))
                // Login uses the JSON API only; disable form login, Basic authentication, and
                // remember-me.
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .rememberMe(AbstractHttpConfigurer::disable)
                .requestCache(cache -> cache.disable());
        return http.build();
    }

    @Bean
    CsrfTokenRepository csrfTokenRepository() {
        return new HttpSessionCsrfTokenRepository();
    }

    // requireExplicitSave (the default): JSON login explicitly saves the context to the session.
    @Bean
    SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    /** Used by login and registration: rotate the session ID and issue a new CSRF token. */
    @Bean
    SessionAuthenticationStrategy sessionAuthenticationStrategy(CsrfTokenRepository csrfTokens) {
        return new CompositeSessionAuthenticationStrategy(
                List.of(
                        new ChangeSessionIdAuthenticationStrategy(),
                        new CsrfAuthenticationStrategy(csrfTokens)));
    }

    @Bean
    PasswordEncoder passwordEncoder(AuthProperties properties) {
        // The {bcrypt} hash prefix supports future algorithm migration without losing existing
        // passwords.
        return new DelegatingPasswordEncoder(
                "bcrypt", Map.of("bcrypt", new BCryptPasswordEncoder(properties.bcryptStrength())));
    }

    @Bean
    UserDetailsService userDetailsService(UserLoginRepository logins) {
        return email ->
                logins.findByEmail(Credentials.normalizeEmail(email))
                        .map(NimboUser::of)
                        .orElseThrow(() -> new UsernameNotFoundException("Invalid credentials."));
    }

    /**
     * DaoAuthenticationProvider also checks a dummy hash for an unknown email, preventing response
     * timing from revealing registered users.
     */
    @Bean
    AuthenticationManager authenticationManager(
            UserDetailsService users, PasswordEncoder passwordEncoder) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(users);
        provider.setPasswordEncoder(passwordEncoder);
        return new ProviderManager(provider);
    }

    private static AuthenticationEntryPoint jsonUnauthorized() {
        return (request, response, e) ->
                writeProblem(
                        response,
                        HttpStatus.UNAUTHORIZED,
                        "AUTHENTICATION_REQUIRED",
                        "Sign in to continue.");
    }

    private static AccessDeniedHandler jsonForbidden() {
        return (request, response, e) -> {
            if (e instanceof CsrfException) {
                writeProblem(
                        response,
                        HttpStatus.FORBIDDEN,
                        "CSRF_INVALID",
                        "Missing or invalid CSRF token. Fetch GET /auth/csrf and send it in the"
                            + " X-CSRF-TOKEN header.");
            } else {
                // Return the same response for unknown accounts and accounts owned by someone else.
                writeProblem(
                        response,
                        HttpStatus.FORBIDDEN,
                        "ACCESS_DENIED",
                        "You cannot access this account.");
            }
        };
    }

    /** Manually written problem+json with fixed text and no request data. */
    static void writeProblem(
            HttpServletResponse response, HttpStatus status, String code, String detail)
            throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter()
                .write(
                        "{\"type\":\"about:blank\",\"title\":\""
                                + status.getReasonPhrase()
                                + "\",\"status\":"
                                + status.value()
                                + ",\"detail\":\""
                                + detail
                                + "\",\"code\":\""
                                + code
                                + "\"}");
    }
}
