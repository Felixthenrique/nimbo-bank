package com.nimbo.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbo.security.AuthException.Code;
import com.nimbo.security.PinHasher.PinHash;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

// Pure PIN hashing and authorization token rules without Spring.
class PinAndTokenUnitTest {

    @Test
    void productionDefaultsAreReasonable() {
        SecurityProperties defaults = new SecurityProperties(null, null, null, null, null, null);
        assertThat(defaults.pinIterations()).isGreaterThanOrEqualTo(600_000);
        assertThat(defaults.maxFailedAttempts()).isEqualTo(5);
        assertThat(defaults.lockDuration()).isEqualTo(Duration.ofMinutes(5));
        assertThat(defaults.authorizationTtl()).isLessThanOrEqualTo(Duration.ofMinutes(2));
        assertThat(defaults.webauthn().rpId()).isEqualTo("localhost");
        assertThat(defaults.webauthn().origins()).containsExactly("http://localhost:5173");
        assertThatThrownBy(() -> new SecurityProperties(10, null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void sameItemHashesDifferentlyWithRandomSaltAndStillMatches() {
        PinHasher hasher = new PinHasher(1_000);
        PinHash first = hasher.hash("246810".toCharArray());
        PinHash second = hasher.hash("246810".toCharArray());
        assertThat(first.salt()).hasSize(16).isNotEqualTo(second.salt());
        assertThat(first.hash()).hasSize(32).isNotEqualTo(second.hash());
        assertThat(first.iterations()).isEqualTo(1_000);
        assertThat(PinHasher.matches("246810".toCharArray(), first)).isTrue();
        assertThat(PinHasher.matches("246811".toCharArray(), first)).isFalse();
    }

    @Test
    void storedIterationsWinOverCurrentConfiguration() {
        PinHash old = new PinHasher(2_000).hash("135792".toCharArray());
        // A new hasher with different settings still verifies the existing PIN.
        new PinHasher(5_000);
        assertThat(PinHasher.matches("135792".toCharArray(), old)).isTrue();
    }

    @Test
    void weakPinRules() {
        assertThat(PinService.isWeak("111111".toCharArray())).isTrue();
        assertThat(PinService.isWeak("345678".toCharArray())).isTrue();
        assertThat(PinService.isWeak("876543".toCharArray())).isTrue();
        for (String weak :
                new String[] {
                    "121212", "909090", "123123", "456456", "112233", "998877", "119922"
                }) {
            assertThat(PinService.isWeak(weak.toCharArray())).as(weak).isTrue();
        }
        assertThat(PinService.isWeak("112238".toCharArray())).isFalse();
        assertThat(PinService.isWeak("246810".toCharArray())).isFalse();
        assertThat(PinService.isWeak("123457".toCharArray())).isFalse();
    }

    @Test
    void tokenIsRandomSingleUseAndExpires() {
        MutableClock clock = new MutableClock();
        MovementAuthorizations tokens =
                new MovementAuthorizations(
                        clock,
                        new SecurityProperties(1_000, 5, null, Duration.ofSeconds(30), null, null));
        MovementIntent intent = MovementIntent.withdrawal(UUID.randomUUID(), 100);

        MovementAuthorizations.Issued a = tokens.issue(intent);
        MovementAuthorizations.Issued b = tokens.issue(intent);
        assertThat(a.token()).isNotEqualTo(b.token()).matches("[A-Za-z0-9_-]{43}");
        assertThat(a.toString()).doesNotContain(a.token());

        tokens.consume(a.token(), intent);
        assertCode(() -> tokens.consume(a.token(), intent), Code.AUTHORIZATION_ALREADY_USED);

        clock.advance(Duration.ofSeconds(30));
        assertCode(() -> tokens.consume(b.token(), intent), Code.AUTHORIZATION_EXPIRED);
        assertCode(() -> tokens.consume(null, intent), Code.AUTHORIZATION_REQUIRED);
        assertCode(() -> tokens.consume("x", intent), Code.AUTHORIZATION_INVALID);
    }

    @Test
    void mismatchedIntentBurnsTheToken() {
        MovementAuthorizations tokens =
                new MovementAuthorizations(
                        new MutableClock(),
                        new SecurityProperties(1_000, 5, null, null, null, null));
        UUID source = UUID.randomUUID();
        String token = tokens.issue(MovementIntent.withdrawal(source, 100)).token();
        assertCode(
                () -> tokens.consume(token, MovementIntent.withdrawal(source, 101)),
                Code.AUTHORIZATION_MISMATCH);
        assertCode(
                () -> tokens.consume(token, MovementIntent.withdrawal(source, 100)),
                Code.AUTHORIZATION_ALREADY_USED);
    }

    @Test
    void parallelConsumersSpendATokenOnlyOnce() throws Exception {
        MovementAuthorizations tokens =
                new MovementAuthorizations(
                        new MutableClock(),
                        new SecurityProperties(1_000, 5, null, null, null, null));
        MovementIntent intent = MovementIntent.withdrawal(UUID.randomUUID(), 100);
        ExecutorService pool = Executors.newFixedThreadPool(16);
        try {
            for (int round = 0; round < 200; round++) {
                String token = tokens.issue(intent).token();
                CountDownLatch start = new CountDownLatch(1);
                List<Future<Boolean>> attempts = new ArrayList<>();
                for (int i = 0; i < 16; i++) {
                    attempts.add(
                            pool.submit(
                                    () -> {
                                        start.await();
                                        try {
                                            tokens.consume(token, intent);
                                            return true;
                                        } catch (AuthException e) {
                                            return false;
                                        }
                                    }));
                }
                start.countDown();
                int wins = 0;
                for (Future<Boolean> attempt : attempts) {
                    wins += attempt.get(10, TimeUnit.SECONDS) ? 1 : 0;
                }
                assertThat(wins).as("round %d", round).isEqualTo(1);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private static void assertCode(Runnable action, Code code) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(
                        AuthException.class, e -> assertThat(e.getCode()).isEqualTo(code));
    }
}
