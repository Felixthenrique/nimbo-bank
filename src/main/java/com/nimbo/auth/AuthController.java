package com.nimbo.auth;

import java.util.UUID;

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

import com.nimbo.account.AccountRepository;
import com.nimbo.auth.LoginException.Code;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import com.nimbo.security.SessionScope;

/**
 * Cadastro, login e sessão atual. O logout ({@code POST /auth/logout}) é do próprio Spring
 * Security: invalida a sessão, apaga o cookie e responde 204.
 *
 * <p>Não há recuperação de senha: sem e-mail real, qualquer "esqueci a senha" seria inseguro ou de
 * mentira. Quem esquecer a senha cria outra conta de teste.
 */
@RestController
@RequestMapping("/auth")
public class AuthController {

    private final AuthenticationManager authenticationManager;
    private final RegistrationService registration;
    private final LoginThrottle throttle;
    private final SessionAuthenticationStrategy sessionStrategy;
    private final SecurityContextRepository contexts;
    private final AccountRepository accounts;
    private final AuthProperties properties;
    private final SecurityContextHolderStrategy holder = SecurityContextHolder.getContextHolderStrategy();

    public AuthController(AuthenticationManager authenticationManager, RegistrationService registration,
                          LoginThrottle throttle, SessionAuthenticationStrategy sessionStrategy,
                          SecurityContextRepository contexts, AccountRepository accounts, AuthProperties properties) {
        this.authenticationManager = authenticationManager;
        this.registration = registration;
        this.throttle = throttle;
        this.sessionStrategy = sessionStrategy;
        this.contexts = contexts;
        this.accounts = accounts;
        this.properties = properties;
    }

    /** Token CSRF da sessão atual (cria a sessão anônima se preciso). Vai no cabeçalho das mutações. */
    @GetMapping("/csrf")
    public CsrfResponse csrf(CsrfToken token) {
        return new CsrfResponse(token.getHeaderName(), token.getToken());
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public SessionUser register(@RequestBody RegisterRequest body, HttpServletRequest request,
                                HttpServletResponse response) {
        throttle.registrationAttempt(request.getRemoteAddr());
        UserLogin login = registration.register(new RegistrationService.NewUser(body.email(), body.holderName(),
                body.password(), body.passwordConfirmation()));
        NimboUser user = NimboUser.of(login);
        user.eraseCredentials();
        // Já entra logado: mesma troca de sessão e de token CSRF do login.
        establish(UsernamePasswordAuthenticationToken.authenticated(user, null, user.getAuthorities()),
                request, response);
        return describe(user);
    }

    @PostMapping("/login")
    public SessionUser login(@RequestBody LoginRequest body, HttpServletRequest request, HttpServletResponse response) {
        String email = Credentials.normalizeEmail(body.email());
        String client = request.getRemoteAddr();
        // Reserva a tentativa (já contada como erro) antes de qualquer conferência.
        throttle.beginLogin(email, client);
        String password = body.password();
        // Aceita também senhas antigas maiores, sem exceder o limite de 72 bytes do BCrypt.
        if (password == null || !Credentials.fitsLoginBounds(password)) {
            throw invalidCredentials();
        }
        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(
                    UsernamePasswordAuthenticationToken.unauthenticated(email, password));
        } catch (AuthenticationException e) {
            // E-mail desconhecido e senha errada dão a mesma resposta (sem enumerar usuários).
            throw invalidCredentials();
        }
        throttle.loginSucceeded(email, client);
        establish(authentication, request, response);
        return describe((NimboUser) authentication.getPrincipal());
    }

    /** Sessão atual. Sem login (ou com a sessão expirada), o Spring Security responde 401. */
    @GetMapping("/me")
    public SessionUser me() {
        return describe(CurrentUser.require());
    }

    /**
     * Login JSON personalizado, como na documentação do Spring Security 6.5 (session-management):
     * aplica a estratégia de sessão (novo ID + novo token CSRF) e salva o contexto explicitamente.
     */
    private void establish(Authentication authentication, HttpServletRequest request, HttpServletResponse response) {
        sessionStrategy.onAuthentication(authentication, request, response);
        SecurityContext context = holder.createEmptyContext();
        context.setAuthentication(authentication);
        holder.setContext(context);
        contexts.saveContext(context, request, response);
        HttpSession session = request.getSession();
        session.setMaxInactiveInterval((int) properties.sessionTimeout().toSeconds());
        // Tokens de movimentação e desafios WebAuthn pedidos antes deste login não valem mais.
        SessionScope.renew(session);
    }

    private SessionUser describe(NimboUser user) {
        return new SessionUser(user.accountId(), user.email(), accounts.require(user.accountId()).getHolderName());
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

    /** O ID da conta aparece como referência para o próprio dono; não serve para entrar. */
    public record SessionUser(UUID accountId, String email, String holderName) {
    }

    public record RegisterRequest(String email, String holderName, String password, String passwordConfirmation) {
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
