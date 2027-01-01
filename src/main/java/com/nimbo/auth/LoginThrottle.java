package com.nimbo.auth;

import com.nimbo.auth.LoginException.Code;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Bounded in-memory attempt limiter.
 *
 * <p>Login: at most {@code max-failed-logins} failures per email, whether registered or not, and
 * {@code max-failed-logins-per-client} per source address within {@code login-lock-duration}.
 * Registration: at most {@code max-registrations-per-client} per window.
 *
 * <p>Known limitations: counters reset on server restart, are not shared across instances, and
 * behind Vite every browser appears as 127.0.0.1, making the per-client limit global. Intended for
 * the local demonstration, not production protection.
 */
@Component
public class LoginThrottle {

    // Truncate oversized keys so a very long email cannot waste memory.
    private static final int MAX_KEY_LENGTH = 120;

    private final Clock clock;
    private final AuthProperties properties;
    private final Map<String, Window> windows;

    public LoginThrottle(Clock clock, AuthProperties properties) {
        this.clock = clock;
        this.properties = properties;
        int cap = properties.maxTrackedKeys();
        // Access order: evict the least recently used key when capacity is exceeded.
        this.windows =
                new LinkedHashMap<>(256, 0.75f, true) {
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
     * Reserves a login attempt before password verification, checking the limit and counting a
     * failure atomically. Concurrent attempts therefore cannot exceed the limit while BCrypt is
     * running. A successful login releases the reservation via {@link #loginSucceeded}; a failed
     * attempt requires no additional bookkeeping.
     */
    public synchronized void beginLogin(String email, String client) {
        long wait =
                Math.max(
                        secondsBlocked(
                                emailKey(email),
                                properties.maxFailedLogins(),
                                properties.loginLockDuration()),
                        secondsBlocked(
                                clientKey(client),
                                properties.maxFailedLoginsPerClient(),
                                properties.loginLockDuration()));
        if (wait > 0) {
            throw new LoginException(
                    Code.LOGIN_THROTTLED,
                    "Too many failed sign-in attempts. Wait before trying again.",
                    wait);
        }
        hit(emailKey(email), properties.loginLockDuration());
        hit(clientKey(client), properties.loginLockDuration());
    }

    /** Successful login resets the email counter and releases the client's reserved attempt. */
    public synchronized void loginSucceeded(String email, String client) {
        windows.remove(emailKey(email));
        Window window = windows.get(clientKey(client));
        if (window != null && window.count > 0) {
            window.count--;
        }
    }

    /** Counts a client's registration, rejecting attempts that exceed its rate-limit window. */
    public synchronized void registrationAttempt(String client) {
        String key = "register:" + cut(client);
        long wait =
                secondsBlocked(
                        key,
                        properties.maxRegistrationsPerClient(),
                        properties.registrationWindow());
        if (wait > 0) {
            throw new LoginException(
                    Code.REGISTRATION_THROTTLED,
                    "Too many accounts created from this client. Wait before trying again.",
                    wait);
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

    /** The window begins with the first attempt; counters reset after it expires. */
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

    /** Number of tracked keys, used by memory-limit tests. */
    synchronized int trackedKeys() {
        return windows.size();
    }
}
