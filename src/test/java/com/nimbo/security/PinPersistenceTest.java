package com.nimbo.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbo.account.AccountService;
import com.nimbo.security.AuthException.Code;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

// Persisted PIN data includes only salt, iterations, hash, attempt counter, and lock expiry.
@SpringBootTest
class PinPersistenceTest {

    static final String PIN = TestAuth.PIN;
    static final String WRONG = "975310";

    @Autowired PinService pins;

    @Autowired AccountService accounts;

    @Autowired JdbcTemplate jdbc;

    private UUID newAccount() {
        return accounts.open("Conta Teste").accountId();
    }

    private Map<String, Object> row(UUID accountId) {
        return jdbc.queryForMap("select * from pin_credentials where account_id = ?", accountId);
    }

    @Test
    void storesOnlyASaltedHashNeverThePin() {
        UUID alice = newAccount();
        UUID bob = newAccount();
        pins.register(alice, PIN.toCharArray(), PIN.toCharArray());
        pins.register(bob, PIN.toCharArray(), PIN.toCharArray());

        Map<String, Object> a = row(alice);
        Map<String, Object> b = row(bob);
        assertThat(a.keySet())
                .containsExactlyInAnyOrder(
                        "account_id",
                        "salt",
                        "iterations",
                        "pin_hash",
                        "failed_attempts",
                        "locked_until");
        assertThat((byte[]) a.get("salt")).hasSize(16);
        assertThat((byte[]) a.get("pin_hash")).hasSize(32);
        assertThat(a.get("iterations")).isEqualTo(1_000);
        // The same PIN on different accounts yields different salts and hashes.
        assertThat((byte[]) a.get("salt")).isNotEqualTo(b.get("salt"));
        assertThat((byte[]) a.get("pin_hash")).isNotEqualTo(b.get("pin_hash"));
        // No column contains the PIN as either text or bytes.
        byte[] plain = PIN.getBytes(StandardCharsets.UTF_8);
        for (Object value : a.values()) {
            assertThat(String.valueOf(value)).doesNotContain(PIN);
            if (value instanceof byte[] bytes) {
                assertThat(new String(bytes, StandardCharsets.ISO_8859_1))
                        .doesNotContain(new String(plain, StandardCharsets.ISO_8859_1));
            }
        }
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from pin_credentials where encode(pin_hash,"
                                    + " 'escape') like ? or encode(salt, 'escape') like ?",
                                Integer.class,
                                "%" + PIN + "%",
                                "%" + PIN + "%"))
                .isZero();
    }

    @Test
    void failuresAndLockAreWrittenToTheDatabase() {
        UUID alice = newAccount();
        pins.register(alice, PIN.toCharArray(), PIN.toCharArray());

        for (int i = 0; i < 2; i++) {
            assertCode(() -> pins.verify(alice, WRONG.toCharArray()), Code.PIN_INCORRECT);
        }
        // The verification threw an error, but the failed attempt persisted rather than rolling
        // back.
        assertThat(row(alice).get("failed_attempts")).isEqualTo(2);

        pins.verify(alice, PIN.toCharArray());
        assertThat(row(alice).get("failed_attempts")).isEqualTo(0);

        for (int i = 0; i < 4; i++) {
            assertCode(() -> pins.verify(alice, WRONG.toCharArray()), Code.PIN_INCORRECT);
        }
        assertCode(() -> pins.verify(alice, WRONG.toCharArray()), Code.PIN_LOCKED);
        Map<String, Object> locked = row(alice);
        assertThat(locked.get("failed_attempts")).isEqualTo(0);
        Instant until = ((Timestamp) locked.get("locked_until")).toInstant();
        assertThat(until)
                .isBetween(
                        Instant.now().plus(Duration.ofMinutes(4)),
                        Instant.now().plus(Duration.ofMinutes(6)));
        assertCode(() -> pins.verify(alice, PIN.toCharArray()), Code.PIN_LOCKED);
    }

    @Test
    void changingThePinReplacesSaltAndHash() {
        UUID alice = newAccount();
        pins.register(alice, PIN.toCharArray(), PIN.toCharArray());
        Map<String, Object> before = row(alice);
        pins.change(alice, PIN.toCharArray(), "135792".toCharArray(), "135792".toCharArray());
        Map<String, Object> after = row(alice);
        assertThat((byte[]) after.get("salt")).isNotEqualTo(before.get("salt"));
        assertThat((byte[]) after.get("pin_hash")).isNotEqualTo(before.get("pin_hash"));
        assertCode(() -> pins.verify(alice, PIN.toCharArray()), Code.PIN_INCORRECT);
        pins.verify(alice, "135792".toCharArray());
    }

    @Test
    void pinNeedsAnExistingAccount() {
        assertThatThrownBy(
                        () ->
                                pins.register(
                                        UUID.randomUUID(), PIN.toCharArray(), PIN.toCharArray()))
                .isNotInstanceOf(AuthException.class);
    }

    // Concurrent registrations with different PINs: exactly one succeeds, and only that PIN
    // verifies afterward.
    @Test
    void concurrentFirstRegistrationHasOneWinner() throws Exception {
        UUID alice = newAccount();
        List<String> candidates =
                List.of(
                        "246810", "135792", "802461", "970531", "314159", "271828", "161803",
                        "141421");
        ExecutorService pool = Executors.newFixedThreadPool(candidates.size());
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> attempts = new ArrayList<>();
        try {
            for (String pin : candidates) {
                attempts.add(
                        pool.submit(
                                () -> {
                                    start.await();
                                    try {
                                        pins.register(alice, pin.toCharArray(), pin.toCharArray());
                                        return true;
                                    } catch (AuthException e) {
                                        assertThat(e.getCode())
                                                .isEqualTo(Code.PIN_ALREADY_CONFIGURED);
                                        return false;
                                    }
                                }));
            }
            start.countDown();
            List<String> winners = new ArrayList<>();
            for (int i = 0; i < candidates.size(); i++) {
                if (attempts.get(i).get(30, TimeUnit.SECONDS)) {
                    winners.add(candidates.get(i));
                }
            }
            assertThat(winners).hasSize(1);
            pins.verify(alice, winners.getFirst().toCharArray());
            assertThat(
                            jdbc.queryForObject(
                                    "select count(*) from pin_credentials where account_id = ?",
                                    Integer.class,
                                    alice))
                    .isEqualTo(1);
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
