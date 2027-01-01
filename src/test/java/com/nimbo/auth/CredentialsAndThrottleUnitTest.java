package com.nimbo.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbo.security.MutableClock;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.InputStream;
import java.time.Duration;
import java.util.Properties;

/** Registration rules, the attempt counter's memory bound, and configured BCrypt cost. */
class CredentialsAndThrottleUnitTest {

    @Test
    void emailIsNormalizedAndRestrictedToTheFictitiousDomain() {
        assertThat(Credentials.requireValidEmail("  Lia.Cirro_1@NIMBO.test "))
                .isEqualTo("lia.cirro_1@nimbo.test");
        assertThat(Credentials.requireValidEmail("a@nimbo.test")).isEqualTo("a@nimbo.test");
        assertThat(Credentials.requireValidEmail("  Lia.Cirro@NIMBO.COM "))
                .isEqualTo("lia.cirro@nimbo.com");
        assertThatThrownBy(() -> Credentials.requireValidEmail("lia@nimbo.tests"))
                .isInstanceOf(LoginException.class);
        assertThatThrownBy(() -> Credentials.requireValidEmail("lia@example.com"))
                .isInstanceOf(LoginException.class);
        assertThatThrownBy(() -> Credentials.requireValidEmail("l".repeat(41) + "@nimbo.test"))
                .isInstanceOf(LoginException.class);
        assertThatThrownBy(() -> Credentials.requireValidEmail(null))
                .isInstanceOf(LoginException.class);
    }

    @Test
    void passwordRespectsTheBcryptByteLimitExactly() {
        String email = "lia@nimbo.test";
        // New passwords: 8 to 16 characters; legacy login accepts up to 64 characters and 72 bytes.
        Credentials.requireValidPassword("é".repeat(8), "é".repeat(8), email);
        Credentials.requireValidPassword("a".repeat(16), "a".repeat(16), email);
        assertThatThrownBy(
                        () -> Credentials.requireValidPassword("a".repeat(7), "a".repeat(7), email))
                .isInstanceOf(LoginException.class);
        assertThatThrownBy(
                        () ->
                                Credentials.requireValidPassword(
                                        "a".repeat(17), "a".repeat(17), email))
                .isInstanceOf(LoginException.class);
        assertThat(Credentials.fitsLoginBounds("é".repeat(36))).isTrue();
        assertThat(Credentials.fitsLoginBounds("é".repeat(37))).isFalse();
        assertThat(Credentials.fitsLoginBounds("a".repeat(64))).isTrue();
        assertThat(Credentials.fitsLoginBounds("a".repeat(65))).isFalse();
        assertThatThrownBy(
                        () ->
                                Credentials.requireValidPassword(
                                        "senha\nquebrada", "senha\nquebrada", email))
                .isInstanceOf(LoginException.class);
        assertThatThrownBy(
                        () -> Credentials.requireValidPassword("          ", "          ", email))
                .isInstanceOf(LoginException.class);
    }

    @Test
    void namesAreFictitiousLookingAndBounded() {
        assertThat(Credentials.requireValidName("  Tomás   d'Cúmulo-Neto "))
                .isEqualTo("Tomás d'Cúmulo-Neto");
        assertThatThrownBy(() -> Credentials.requireValidName("x".repeat(61)))
                .isInstanceOf(LoginException.class);
        assertThatThrownBy(() -> Credentials.requireValidName("<b>Lia</b>"))
                .isInstanceOf(LoginException.class);
    }

    @Test
    void throttleKeepsABoundedNumberOfKeys() {
        AuthProperties properties =
                new AuthProperties(
                        4,
                        null,
                        5,
                        Duration.ofMinutes(15),
                        1_000_000,
                        10,
                        Duration.ofHours(1),
                        100);
        LoginThrottle throttle = new LoginThrottle(new MutableClock(), properties);
        for (int i = 0; i < 5_000; i++) {
            throttle.beginLogin("ninguem" + i + "@nimbo.test", "127.0.0.1");
        }
        assertThat(throttle.trackedKeys()).isLessThanOrEqualTo(100);
        // Oversized emails are reduced to short keys.
        throttle.beginLogin("x".repeat(100_000), "127.0.0.1");
        assertThat(throttle.trackedKeys()).isLessThanOrEqualTo(100);
    }

    @Test
    void throttleWindowEndsAfterTheConfiguredTime() {
        MutableClock clock = new MutableClock();
        LoginThrottle throttle =
                new LoginThrottle(
                        clock,
                        new AuthProperties(
                                null, null, 2, Duration.ofMinutes(10), null, null, null, null));
        throttle.beginLogin("lia@nimbo.test", "c");
        throttle.beginLogin("lia@nimbo.test", "c");
        assertThatThrownBy(() -> throttle.beginLogin("lia@nimbo.test", "c"))
                .isInstanceOf(LoginException.class)
                .extracting(e -> ((LoginException) e).getRetryAfterSeconds())
                .isEqualTo(600L);
        clock.advance(Duration.ofMinutes(10));
        throttle.beginLogin("lia@nimbo.test", "c");
    }

    @Test
    void parallelAttemptsNeverPassTheLimitAndSuccessGivesTheReservationBack() throws Exception {
        LoginThrottle throttle =
                new LoginThrottle(
                        new MutableClock(),
                        new AuthProperties(
                                null, null, 5, Duration.ofMinutes(15), 7, null, null, null));
        int threads = 64;
        java.util.concurrent.ExecutorService pool =
                java.util.concurrent.Executors.newFixedThreadPool(16);
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        java.util.List<java.util.concurrent.Future<Boolean>> results = new java.util.ArrayList<>();
        for (int i = 0; i < threads; i++) {
            results.add(
                    pool.submit(
                            () -> {
                                start.await();
                                try {
                                    throttle.beginLogin("alvo@nimbo.test", "c");
                                    return true;
                                } catch (LoginException blocked) {
                                    return false;
                                }
                            }));
        }
        start.countDown();
        int allowed = 0;
        for (var result : results) {
            allowed += result.get() ? 1 : 0;
        }
        pool.shutdown();
        assertThat(allowed).isEqualTo(5);

        // Client with 5 of 7 attempts used: successful login releases the reservation and resets
        // the email counter.
        throttle.beginLogin("outra@nimbo.test", "c");
        throttle.loginSucceeded("outra@nimbo.test", "c");
        throttle.beginLogin("outra@nimbo.test", "c");
        throttle.beginLogin("mais@nimbo.test", "c");
        assertThatThrownBy(() -> throttle.beginLogin("terceira@nimbo.test", "c"))
                .isInstanceOf(LoginException.class);
    }

    @Test
    void applicationUsesAStrongBcryptCostByDefault() throws Exception {
        assertThat(
                        new AuthProperties(null, null, null, null, null, null, null, null)
                                .bcryptStrength())
                .isEqualTo(12);
        Properties app = new Properties();
        try (InputStream in = new ClassPathResource("application.properties").getInputStream()) {
            app.load(in);
        }
        assertThat(app.getProperty("nimbo.auth.bcrypt-strength")).isEqualTo("12");
        assertThat(app.getProperty("server.servlet.session.cookie.http-only")).isEqualTo("true");
        assertThat(app.getProperty("server.servlet.session.cookie.same-site")).isEqualTo("strict");
        assertThat(app.getProperty("server.address")).isEqualTo("127.0.0.1");
        assertThatThrownBy(() -> new AuthProperties(3, null, null, null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
