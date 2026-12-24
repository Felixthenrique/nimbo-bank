package com.nimbo.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.nimbo.auth.LoginException.Code;

/**
 * Limite simples de tentativas, só em memória e com tamanho máximo.
 *
 * <p>Login: até {@code max-failed-logins} erros por e-mail (exista ou não a conta, para não revelar
 * quem tem cadastro) e {@code max-failed-logins-per-client} por endereço de origem, numa janela de
 * {@code login-lock-duration}. Cadastro: até {@code max-registrations-per-client} por janela.
 *
 * <p>Limitações assumidas: zera ao reiniciar o servidor, não é compartilhado entre instâncias e,
 * atrás do proxy do Vite, todo navegador chega como 127.0.0.1 (o limite por cliente vira global).
 * Serve para a demonstração local, não como proteção de produção.
 */
@Component
public class LoginThrottle {

    // Chaves maiores que isso são cortadas: um e-mail gigante não ocupa memória à toa.
    private static final int MAX_KEY_LENGTH = 120;

    private final Clock clock;
    private final AuthProperties properties;
    private final Map<String, Window> windows;

    public LoginThrottle(Clock clock, AuthProperties properties) {
        this.clock = clock;
        this.properties = properties;
        int cap = properties.maxTrackedKeys();
        // Ordem de acesso: ao passar do limite, sai a chave usada há mais tempo.
        this.windows = new LinkedHashMap<>(256, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Window> eldest) {
                return size() > cap;
            }
        };
    }

    private static final class Window {
        final Instant start;
        int count;

        Window(Instant start) {
            this.start = start;
        }
    }

    /**
     * Reserva uma tentativa de login antes de conferir a senha: confere o limite e já conta a
     * tentativa como erro, numa única operação. Assim, várias tentativas em paralelo não passam
     * do limite enquanto o BCrypt ainda está rodando. Login certo devolve a reserva em
     * {@link #loginSucceeded}; erro não precisa de mais nada.
     */
    public synchronized void beginLogin(String email, String client) {
        long wait = Math.max(
                secondsBlocked(emailKey(email), properties.maxFailedLogins(), properties.loginLockDuration()),
                secondsBlocked(clientKey(client), properties.maxFailedLoginsPerClient(), properties.loginLockDuration()));
        if (wait > 0) {
            throw new LoginException(Code.LOGIN_THROTTLED,
                    "Too many failed sign-in attempts. Wait before trying again.", wait);
        }
        hit(emailKey(email), properties.loginLockDuration());
        hit(clientKey(client), properties.loginLockDuration());
    }

    /** Login certo zera o contador do e-mail e devolve a tentativa reservada do cliente. */
    public synchronized void loginSucceeded(String email, String client) {
        windows.remove(emailKey(email));
        Window window = windows.get(clientKey(client));
        if (window != null && window.count > 0) {
            window.count--;
        }
    }

    /** Conta um cadastro do cliente, recusando quando passa do limite da janela. */
    public synchronized void registrationAttempt(String client) {
        String key = "register:" + cut(client);
        long wait = secondsBlocked(key, properties.maxRegistrationsPerClient(), properties.registrationWindow());
        if (wait > 0) {
            throw new LoginException(Code.REGISTRATION_THROTTLED,
                    "Too many accounts created from this client. Wait before trying again.", wait);
        }
        hit(key, properties.registrationWindow());
    }

    private long secondsBlocked(String key, int max, Duration length) {
        Window window = current(key, length);
        if (window == null || window.count < max) {
            return 0;
        }
        Duration left = Duration.between(clock.instant(), window.start.plus(length));
        return Math.max(1, (left.toMillis() + 999) / 1000);
    }

    private void hit(String key, Duration length) {
        Window window = current(key, length);
        if (window == null) {
            window = new Window(clock.instant());
            windows.put(key, window);
        }
        window.count++;
    }

    /** A janela vale a partir da primeira tentativa; depois do prazo, começa do zero. */
    private Window current(String key, Duration length) {
        Window window = windows.get(key);
        if (window != null && !clock.instant().isBefore(window.start.plus(length))) {
            windows.remove(key);
            return null;
        }
        return window;
    }

    private static String emailKey(String email) {
        return "email:" + cut(email);
    }

    private static String clientKey(String client) {
        return "client:" + cut(client);
    }

    private static String cut(String value) {
        String text = value == null ? "" : value;
        return text.length() > MAX_KEY_LENGTH ? text.substring(0, MAX_KEY_LENGTH) : text;
    }

    /** Quantas chaves estão sendo acompanhadas (para os testes do limite de memória). */
    synchronized int trackedKeys() {
        return windows.size();
    }
}
