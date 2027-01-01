package com.nimbo.security;

import com.nimbo.security.AuthException.Code;
import com.nimbo.security.PinHasher.PinHash;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

/**
 * Six-digit fictitious transaction PINs, persisted in PostgreSQL only as PBKDF2 hashes with random
 * salts, together with failed-attempt counters and lock expiry.
 *
 * <p>Verification locks the PIN row ({@code SELECT ... FOR UPDATE}) so concurrent incorrect
 * attempts are counted individually and cannot bypass the limit, even across server instances.
 * Reaching the limit temporarily locks the account.
 *
 * <p>An incorrect PIN must persist the failed attempt while returning an error. Verification
 * therefore runs inside a {@link TransactionTemplate} that returns an error rather than throwing
 * it; the counter commits before the exception is raised.
 *
 * <p>PIN recovery is not supported. Changing an existing PIN requires the current PIN. Persisted
 * credentials prevent a restart from permitting another registration.
 */
@Service
public class PinService {

    private final PinHasher hasher;
    private final Clock clock;
    private final int maxFailedAttempts;
    private final Duration lockDuration;
    private final PinCredentialRepository pins;
    private final TransactionTemplate transaction;

    public PinService(
            SecurityProperties properties,
            Clock clock,
            PinCredentialRepository pins,
            PlatformTransactionManager transactionManager) {
        this.hasher = new PinHasher(properties.pinIterations());
        this.clock = clock;
        this.maxFailedAttempts = properties.maxFailedAttempts();
        this.lockDuration = properties.lockDuration();
        this.pins = pins;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public record PinStatus(
            boolean configured, boolean locked, Long retryAfterSeconds, int remainingAttempts) {}

    public PinStatus status(UUID accountId) {
        Instant now = clock.instant();
        return pins.findById(accountId)
                .map(
                        pin -> {
                            boolean locked = isLocked(pin, now);
                            return new PinStatus(
                                    true,
                                    locked,
                                    locked ? secondsUntil(pin.lockedUntil(), now) : null,
                                    locked ? 0 : maxFailedAttempts - pin.failedAttempts());
                        })
                .orElseGet(() -> new PinStatus(false, false, null, maxFailedAttempts));
    }

    public boolean isConfigured(UUID accountId) {
        return pins.existsById(accountId);
    }

    /** Initial registration succeeds only once per account, even with concurrent requests. */
    public void register(UUID accountId, char[] pin, char[] confirmation) {
        try {
            requireNewPin(pin, confirmation);
            PinHash hash = hasher.hash(pin);
            Integer inserted =
                    transaction.execute(
                            status ->
                                    pins.insertIfAbsent(
                                            accountId,
                                            hash.salt(),
                                            hash.iterations(),
                                            hash.hash()));
            if (inserted == null || inserted == 0) {
                throw new AuthException(
                        Code.PIN_ALREADY_CONFIGURED,
                        "This account already has a PIN. Change it with the current PIN.");
            }
        } finally {
            wipe(pin, confirmation);
        }
    }

    /** Changes the PIN after verifying the current one under the same attempt and lockout rules. */
    public void change(UUID accountId, char[] currentPin, char[] newPin, char[] confirmation) {
        try {
            requireNewPin(newPin, confirmation);
            requireFormat(currentPin);
            PinHash next = hasher.hash(newPin);
            throwIfPresent(
                    transaction.execute(
                            status -> {
                                PinCredential pin = pins.findForUpdate(accountId).orElse(null);
                                AuthException failure = check(pin, currentPin);
                                if (failure == null) {
                                    pin.replacePin(next);
                                }
                                return failure;
                            }));
        } finally {
            wipe(currentPin, newPin, confirmation);
        }
    }

    /** Verifies the PIN; a failure counts toward the attempt limit. Wipes the array afterward. */
    public void verify(UUID accountId, char[] pin) {
        try {
            requireFormat(pin);
            throwIfPresent(
                    transaction.execute(
                            status -> check(pins.findForUpdate(accountId).orElse(null), pin)));
        } finally {
            wipe(pin);
        }
    }

    private record PurchaseProof(String version, AuthException failure) {}

    /**
     * Verify the PIN and bind the proof to that exact credential version, under the same row lock.
     */
    String verifyForPurchase(UUID accountId, char[] pin) {
        try {
            requireFormat(pin);
            PurchaseProof result =
                    transaction.execute(
                            status -> {
                                PinCredential credential =
                                        pins.findForUpdate(accountId).orElse(null);
                                AuthException failure = check(credential, pin);
                                return new PurchaseProof(
                                        failure == null ? version(credential) : null, failure);
                            });
            throwIfPresent(result.failure());
            return result.version();
        } finally {
            wipe(pin);
        }
    }

    /**
     * A changed PIN or an active lock invalidates recent purchase access in every login session.
     */
    String purchaseVersion(UUID accountId) {
        return pins.findById(accountId)
                .filter(pin -> !isLocked(pin, clock.instant()))
                .map(PinService::version)
                .orElse(null);
    }

    private static String version(PinCredential credential) {
        // A fresh, random salt is generated for every PIN change. It never leaves the server.
        return Base64.getEncoder().encodeToString(credential.pin().salt());
    }

    /**
     * Verifies the PIN while its row is already locked and updates the counter. Returns the error
     * to be thrown after commit, or null on success.
     */
    private AuthException check(PinCredential stored, char[] pin) {
        if (stored == null) {
            return new AuthException(
                    Code.PIN_NOT_CONFIGURED,
                    "Create a movement PIN in Profile > Security before confirming operations.");
        }
        Instant now = clock.instant();
        if (isLocked(stored, now)) {
            return locked(stored.lockedUntil(), now);
        }
        stored.lockedUntil(null);
        if (PinHasher.matches(pin, stored.pin())) {
            stored.failedAttempts(0);
            return null;
        }
        int failures = stored.failedAttempts() + 1;
        if (failures >= maxFailedAttempts) {
            stored.failedAttempts(0);
            stored.lockedUntil(now.plus(lockDuration));
            return locked(stored.lockedUntil(), now);
        }
        stored.failedAttempts(failures);
        int remaining = maxFailedAttempts - failures;
        return new AuthException(
                Code.PIN_INCORRECT,
                "Incorrect PIN. " + remaining + " attempt(s) left.",
                Map.of("remainingAttempts", remaining));
    }

    private static void throwIfPresent(AuthException failure) {
        if (failure != null) {
            throw failure;
        }
    }

    private static boolean isLocked(PinCredential pin, Instant now) {
        return pin.lockedUntil() != null && now.isBefore(pin.lockedUntil());
    }

    private static AuthException locked(Instant until, Instant now) {
        long seconds = secondsUntil(until, now);
        return new AuthException(
                Code.PIN_LOCKED,
                "Too many incorrect PINs. Try again in " + seconds + " second(s).",
                Map.of("retryAfterSeconds", seconds));
    }

    private static long secondsUntil(Instant until, Instant now) {
        return Math.max(1, (Duration.between(now, until).toMillis() + 999) / 1000);
    }

    private static void requireNewPin(char[] pin, char[] confirmation) {
        requireFormat(pin);
        if (confirmation == null || !Arrays.equals(pin, confirmation)) {
            throw new AuthException(
                    Code.PIN_CONFIRMATION_MISMATCH, "The PIN and its confirmation do not match.");
        }
        if (isWeak(pin)) {
            throw new AuthException(
                    Code.WEAK_PIN,
                    "Avoid identical digits, straight sequences and repeated blocks or pairs.");
        }
    }

    static void requireFormat(char[] pin) {
        boolean valid = pin != null && pin.length == 6;
        for (int i = 0; valid && i < pin.length; i++) {
            valid = pin[i] >= '0' && pin[i] <= '9';
        }
        if (!valid) {
            throw new AuthException(Code.INVALID_PIN_FORMAT, "The PIN must have exactly 6 digits.");
        }
    }

    static boolean isWeak(char[] pin) {
        boolean same = true;
        boolean up = true;
        boolean down = true;
        for (int i = 1; i < pin.length; i++) {
            int step = pin[i] - pin[i - 1];
            same &= step == 0;
            up &= step == 1;
            down &= step == -1;
        }
        // Reject repeated blocks (121212, 123123) and three pairs of digits (112233).
        boolean repeatedTwo = true;
        boolean repeatedThree = true;
        for (int i = 2; i < pin.length; i++) {
            repeatedTwo &= pin[i] == pin[i % 2];
            if (i >= 3) {
                repeatedThree &= pin[i] == pin[i % 3];
            }
        }
        boolean paired = pin[0] == pin[1] && pin[2] == pin[3] && pin[4] == pin[5];
        return same || up || down || repeatedTwo || repeatedThree || paired;
    }

    private static void wipe(char[]... values) {
        for (char[] value : values) {
            if (value != null) {
                Arrays.fill(value, '\0');
            }
        }
    }
}
