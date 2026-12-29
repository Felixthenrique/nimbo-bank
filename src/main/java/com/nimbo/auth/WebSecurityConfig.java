package com.nimbo.auth;

import java.io.IOException;
import java.util.List;
import java.util.Map;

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
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Login por sessão com o Spring Security 6.5.
 *
 * <ul>
 * <li>Lista explícita de rotas e métodos; o resto é negado ({@code denyAll}), inclusive barra no
 * final e métodos não previstos. Públicas: {@code /auth/csrf}, cadastro, login e logout.</li>
 * <li>Rotas da conta exigem que a sessão seja dona da conta do caminho
 * ({@link AccountOwnerAuthorization}). {@code POST /transfers} confere a origem no controller.</li>
 * <li>Sessão no servidor (memória do Tomcat) com cookie HttpOnly e SameSite=Strict; o ID muda no
 * login e no cadastro (proteção contra fixação) e a sessão inteira é invalidada no logout.</li>
 * <li>CSRF em toda mutação, inclusive login, cadastro e logout. O token fica na sessão e o frontend
 * o busca em {@code GET /auth/csrf} e envia no cabeçalho {@code X-CSRF-TOKEN}.</li>
 * <li>Erros em JSON: 401 sem login, 403 para CSRF inválido ou conta de outra pessoa.</li>
 * </ul>
 */
@Configuration
@EnableConfigurationProperties(AuthProperties.class)
class WebSecurityConfig {

    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http, CsrfTokenRepository csrfTokens,
                                    SecurityContextRepository contexts,
                                    @Value("${server.servlet.session.cookie.name:NIMBO_SESSION}") String sessionCookie)
            throws Exception {
        AccountOwnerAuthorization owner = new AccountOwnerAuthorization();
        String account = "/accounts/{accountId}";
        http
                .authorizeHttpRequests(requests -> requests
                        // Páginas de erro internas do container; o conteúdo continua protegido acima delas.
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        // Públicas: só o necessário para entrar.
                        .requestMatchers(HttpMethod.GET, "/auth/csrf").permitAll()
                        .requestMatchers(HttpMethod.POST, "/auth/register", "/auth/login", "/auth/logout").permitAll()
                        // Logado, sem conta no caminho. /transfers confere a origem no controller;
                        // POST /accounts só responde 410.
                        .requestMatchers(HttpMethod.GET, "/auth/me").authenticated()
                        .requestMatchers(HttpMethod.POST, "/accounts", "/transfers", "/pix/demo-recipients")
                        .authenticated()
                        // Rotas da conta, uma a uma: só o dono da conta do caminho.
                        .requestMatchers(HttpMethod.GET, account, account + "/statement", account + "/movements/{requestId}", account + "/pix-keys",
                                account + "/pix/recipient", account + "/security").access(owner)
                        .requestMatchers(HttpMethod.POST, account + "/deposits", account + "/withdrawals",
                                account + "/pix-keys", account + "/pix-keys/random", account + "/pix/transfers",
                                account + "/security/pin", account + "/security/pin/verification",
                                account + "/security/authorizations",
                                account + "/security/webauthn/registration-options",
                                account + "/security/webauthn/registrations",
                                account + "/security/webauthn/authentication-options",
                                account + "/security/webauthn/authorizations",
                                account + "/security/webauthn/credentials/removal").access(owner)
                        .requestMatchers(HttpMethod.GET, account + "/credit", account + "/credit/card",
                                account + "/credit/card/invoices", account + "/credit/loans").access(owner)
                        .requestMatchers(HttpMethod.POST, account + "/credit/card", account + "/credit/card/details",
                                account + "/credit/card/lock", account + "/credit/card/purchases", account + "/credit/card/invoices/{month}/payments",
                                account + "/credit/loans/quote", account + "/credit/loans",
                                account + "/credit/loans/{loanId}/installments/{number}/payments").access(owner)
                        .requestMatchers(HttpMethod.PUT, account + "/security/pin").access(owner)
                        .requestMatchers(HttpMethod.DELETE, account + "/pix-keys/{keyId}").access(owner)
                        // Qualquer outra rota ou método: negado (anônimo recebe 401, logado 403).
                        .anyRequest().denyAll())
                .securityContext(context -> context.securityContextRepository(contexts))
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED)
                        .sessionFixation(fixation -> fixation.changeSessionId()))
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfTokens)
                        .csrfTokenRequestHandler(new HeaderOnlyCsrfTokenRequestHandler()))
                .logout(logout -> logout
                        .logoutUrl("/auth/logout")
                        .invalidateHttpSession(true)
                        .clearAuthentication(true)
                        .deleteCookies(sessionCookie)
                        .logoutSuccessHandler(new HttpStatusReturningLogoutSuccessHandler(HttpStatus.NO_CONTENT)))
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint(jsonUnauthorized())
                        .accessDeniedHandler(jsonForbidden()))
                .headers(headers -> headers
                        // Os padrões já mandam Cache-Control: no-store e X-Content-Type-Options: nosniff.
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.NO_REFERRER))
                        .frameOptions(frame -> frame.deny()))
                // Login é só pela API JSON; nada de formulário, Basic ou "lembrar de mim".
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

    // requireExplicitSave (padrão no 6.x): o login JSON grava o contexto na sessão de propósito.
    @Bean
    SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    /** Usado pelo login e pelo cadastro: troca o ID da sessão e gera um novo token CSRF. */
    @Bean
    SessionAuthenticationStrategy sessionAuthenticationStrategy(CsrfTokenRepository csrfTokens) {
        return new CompositeSessionAuthenticationStrategy(List.of(
                new ChangeSessionIdAuthenticationStrategy(),
                new CsrfAuthenticationStrategy(csrfTokens)));
    }

    @Bean
    PasswordEncoder passwordEncoder(AuthProperties properties) {
        // O prefixo {bcrypt} no hash permite trocar o algoritmo no futuro sem perder as senhas gravadas.
        return new DelegatingPasswordEncoder("bcrypt",
                Map.of("bcrypt", new BCryptPasswordEncoder(properties.bcryptStrength())));
    }

    @Bean
    UserDetailsService userDetailsService(UserLoginRepository logins) {
        return email -> logins.findByEmail(Credentials.normalizeEmail(email))
                .map(NimboUser::of)
                .orElseThrow(() -> new UsernameNotFoundException("Invalid credentials."));
    }

    /**
     * O DaoAuthenticationProvider também confere um hash falso quando o e-mail não existe, para o
     * tempo de resposta não revelar quem tem cadastro.
     */
    @Bean
    AuthenticationManager authenticationManager(UserDetailsService users, PasswordEncoder passwordEncoder) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(users);
        provider.setPasswordEncoder(passwordEncoder);
        return new ProviderManager(provider);
    }

    private static AuthenticationEntryPoint jsonUnauthorized() {
        return (request, response, e) -> writeProblem(response, HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED",
                "Sign in to continue.");
    }

    private static AccessDeniedHandler jsonForbidden() {
        return (request, response, e) -> {
            if (e instanceof CsrfException) {
                writeProblem(response, HttpStatus.FORBIDDEN, "CSRF_INVALID",
                        "Missing or invalid CSRF token. Fetch GET /auth/csrf and send it in the X-CSRF-TOKEN header.");
            } else {
                // Mesma resposta para conta inexistente ou de outra pessoa.
                writeProblem(response, HttpStatus.FORBIDDEN, "ACCESS_DENIED", "You cannot access this account.");
            }
        };
    }

    /** Problem+json escrito à mão: textos fixos, sem dados da requisição. */
    static void writeProblem(HttpServletResponse response, HttpStatus status, String code, String detail)
            throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"type\":\"about:blank\",\"title\":\"" + status.getReasonPhrase()
                + "\",\"status\":" + status.value() + ",\"detail\":\"" + detail + "\",\"code\":\"" + code + "\"}");
    }
}
