package com.nimbo.auth;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.nimbo.account.AccountService;
import com.nimbo.auth.LoginException.Code;
import com.nimbo.demo.PublicDemoQuota;
import com.nimbo.security.SessionScope;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.UUID;

/**
 * Registration, sign-in, and current session. Spring Security handles logout ({@code POST
 * /auth/logout}), invalidates the session, clears the cookie, and returns 204.
 *
 * <p>Password recovery is not supported: without a real email address it cannot be implemented
 * securely. Users who forget their password can register another test account.
 */
@RestController
@RequestMapping("/auth")
public class AuthController {

    private final AuthenticationManager authenticationManager;
    private final RegistrationService registration;
    private final LoginThrottle throttle;
    private final SessionAuthenticationStrategy sessionStrategy;
    private final SecurityContextRepository contexts;
    private final AccountService accounts;
    private final AuthProperties properties;
    private final PublicDemoQuota publicQuota;
    private final GuestAccountService guests;
    private final SecurityContextHolderStrategy holder =
            SecurityContextHolder.getContextHolderStrategy();

    public AuthController(
            AuthenticationManager authenticationManager,
            RegistrationService registration,
            LoginThrottle throttle,
            SessionAuthenticationStrategy sessionStrategy,
            SecurityContextRepository contexts,
            AccountService accounts,
            AuthProperties properties,
            PublicDemoQuota publicQuota,
            GuestAccountService guests) {
        this.authenticationManager = authenticationManager;
        this.registration = registration;
        this.throttle = throttle;
        this.sessionStrategy = sessionStrategy;
        this.contexts = contexts;
        this.accounts = accounts;
        this.properties = properties;
        this.publicQuota = publicQuota;
        this.guests = guests;
    }

    /**
     * CSRF token for the current session, creating an anonymous session if needed. Send it in the
     * header for state-changing requests.
     */
    @GetMapping("/csrf")
    public CsrfResponse csrf(CsrfToken token, HttpServletRequest request) {
        CsrfResponse response = new CsrfResponse(token.getHeaderName(), token.getToken());
        // Unauthenticated CSRF sessions should not occupy memory for the full signed-in lifetime.
        if (publicQuota.enabled()) {
            Authentication authentication = holder.getContext().getAuthentication();
            if (authentication == null || !(authentication.getPrincipal() instanceof NimboUser)) {
                HttpSession session = request.getSession(false);
                if (session != null) session.setMaxInactiveInterval(300);
            }
        }
        return response;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public SessionUser register(
            @RequestBody RegisterRequest body,
            HttpServletRequest request,
            HttpServletResponse response) {
        throttle.registrationAttempt(request.getRemoteAddr());
        UserLogin login =
                registration.register(
                        new RegistrationService.NewUser(
                                body.email(),
                                body.holderName(),
                                body.password(),
                                body.passwordConfirmation()));
        NimboUser user = NimboUser.of(login);
        user.eraseCredentials();
        // Sign the user in immediately, rotating the session ID and CSRF token as in normal login.
        establish(
                UsernamePasswordAuthenticationToken.authenticated(
                        user, null, user.getAuthorities()),
                request,
                response);
        return describe(user);
    }

    /** Create an isolated guest account; no password or reusable credential is created. */
    @PostMapping("/guest")
    @ResponseStatus(HttpStatus.CREATED)
    public SessionUser guest(HttpServletRequest request, HttpServletResponse response) {
        Authentication existing = holder.getContext().getAuthentication();
        if (existing != null && existing.getPrincipal() instanceof NimboUser user) {
            // Do not silently replace an existing session, or allocate another account on a
            // repeated click.
            if (user.guestExpiresAt() != null) return describe(user);
            throw new LoginException(
                    Code.EXISTING_SESSION, "Sign out before starting a temporary demonstration.");
        }
        throttle.registrationAttempt(request.getRemoteAddr());
        NimboUser user = guests.create();
        establish(
                UsernamePasswordAuthenticationToken.authenticated(
                        user, null, user.getAuthorities()),
                request,
                response);
        return describe(user);
    }

    @PostMapping("/login")
    public SessionUser login(
            @RequestBody LoginRequest body,
            HttpServletRequest request,
            HttpServletResponse response) {
        String email = Credentials.normalizeEmail(body.email());
        String client = request.getRemoteAddr();
        // Reserve the attempt and count it as a failure before verifying credentials.
        throttle.beginLogin(email, client);
        String password = body.password();
        // Accept older, longer passwords without exceeding BCrypt's 72-byte limit.
        if (password == null || !Credentials.fitsLoginBounds(password)) {
            throw invalidCredentials();
        }
        Authentication authentication;
        try {
            authentication =
                    authenticationManager.authenticate(
                            UsernamePasswordAuthenticationToken.unauthenticated(email, password));
        } catch (AuthenticationException e) {
            // Unknown email and incorrect password return the same response to prevent user
            // enumeration.
            throw invalidCredentials();
        }
        throttle.loginSucceeded(email, client);
        establish(authentication, request, response);
        return describe((NimboUser) authentication.getPrincipal());
    }

    /** Current session. Spring Security returns 401 for unauthenticated or expired sessions. */
    @GetMapping("/me")
    public SessionUser me() {
        return describe(CurrentUser.require());
    }

    /**
     * Custom JSON login following Spring Security session-management documentation: apply the
     * session strategy (new ID and CSRF token) and explicitly save the security context.
     */
    private void establish(
            Authentication authentication,
            HttpServletRequest request,
            HttpServletResponse response) {
        sessionStrategy.onAuthentication(authentication, request, response);
        SecurityContext context = holder.createEmptyContext();
        context.setAuthentication(authentication);
        holder.setContext(context);
        contexts.saveContext(context, request, response);
        HttpSession session = request.getSession();
        session.setMaxInactiveInterval((int) properties.sessionTimeout().toSeconds());
        // Movement authorization tokens and WebAuthn challenges issued before login are no longer
        // valid.
        SessionScope.renew(session);
    }

    private SessionUser describe(NimboUser user) {
        return new SessionUser(
                user.accountId(),
                user.email(),
                accounts.holderName(user.accountId()),
                user.guestExpiresAt());
    }

    private static LoginException invalidCredentials() {
        return new LoginException(Code.INVALID_CREDENTIALS, "Invalid e-mail or password.");
    }

    public record CsrfResponse(String headerName, String token) {
        @Override
        public String toString() {
            return "CsrfResponse[headerName=" + headerName + ", token=***]";
        }
    }

    /**
     * The account ID is exposed only as a reference for its owner; it is not a login credential.
     */
    public record SessionUser(
            UUID accountId,
            String email,
            String holderName,
            @JsonInclude(JsonInclude.Include.NON_NULL) Instant guestExpiresAt) {}

    public record RegisterRequest(
            String email, String holderName, String password, String passwordConfirmation) {
        @Override
        public String toString() {
            return "RegisterRequest[email=" + email + ", password=***]";
        }
    }

    public record LoginRequest(String email, String password) {
        @Override
        public String toString() {
            return "LoginRequest[email=" + email + ", password=***]";
        }
    }
}
