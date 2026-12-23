package com.nimbo.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Service;

import com.nimbo.security.AuthException.Code;
import com.nimbo.security.PinHasher.PinHash;

/**
 * PIN de movimentação (6 dígitos, fictício) de cada conta, guardado só como hash PBKDF2.
 *
 * <p>Cada conta tem um estado próprio, e todas as operações nele são feitas sob a trava desse
 * estado. Assim, tentativas simultâneas com PIN errado são contadas uma a uma e nunca passam
 * do limite. Ao atingir o limite, a conta fica bloqueada por um tempo curto.
 *
 * <p>Não existe "esqueci o PIN": o simulador não tem login, então ninguém consegue provar que é
 * o dono da conta sem o PIN atual. A troca exige o PIN atual.
 */
@Service
public class PinService {

    private final PinHasher hasher;
    private final Clock clock;
    private final int maxFailedAttempts;
    private final Duration lockDuration;
    private final Map<UUID, PinState> states = new ConcurrentHashMap<>();

    public PinService(SecurityProperties properties, Clock clock) {
        this.hasher = new PinHasher(properties.pinIterations());
        this.clock = clock;
        this.maxFailedAttempts = properties.maxFailedAttempts();
        this.lockDuration = properties.lockDuration();
    }

    private static final class PinState {
        PinHash pin;
        int failures;
        Instant lockedUntil;
    }

    public record PinStatus(boolean configured, boolean locked, Long retryAfterSeconds, int remainingAttempts) {
    }

    public PinStatus status(UUID accountId) {
        PinState state = stateOf(accountId);
        synchronized (state) {
            Instant now = clock.instant();
            expireLock(state, now);
            boolean locked = state.lockedUntil != null;
            return new PinStatus(state.pin != null, locked, locked ? secondsUntil(state.lockedUntil, now) : null,
                    locked ? 0 : maxFailedAttempts - state.failures);
        }
    }

    public boolean isConfigured(UUID accountId) {
        PinState state = stateOf(accountId);
        synchronized (state) {
            return state.pin != null;
        }
    }

    /** Cadastro inicial: só funciona uma vez por conta. */
    public void register(UUID accountId, char[] pin, char[] confirmation) {
        try {
            requireNewPin(pin, confirmation);
            PinState state = stateOf(accountId);
            synchronized (state) {
                if (state.pin != null) {
                    throw new AuthException(Code.PIN_ALREADY_CONFIGURED,
                            "This account already has a PIN. Change it with the current PIN.");
                }
                state.pin = hasher.hash(pin);
                state.failures = 0;
                state.lockedUntil = null;
            }
        } finally {
            wipe(pin, confirmation);
        }
    }

    /** Troca o PIN. O PIN atual é conferido com as mesmas regras de tentativas e bloqueio. */
    public void change(UUID accountId, char[] currentPin, char[] newPin, char[] confirmation) {
        try {
            requireNewPin(newPin, confirmation);
            PinState state = stateOf(accountId);
            synchronized (state) {
                verifyLocked(state, currentPin);
                state.pin = hasher.hash(newPin);
            }
        } finally {
            wipe(currentPin, newPin, confirmation);
        }
    }

    /** Confere o PIN; um erro conta como tentativa falha. O array é apagado ao final. */
    public void verify(UUID accountId, char[] pin) {
        try {
            PinState state = stateOf(accountId);
            synchronized (state) {
                verifyLocked(state, pin);
            }
        } finally {
            wipe(pin);
        }
    }

    private void verifyLocked(PinState state, char[] pin) {
        requireFormat(pin);
        if (state.pin == null) {
            throw new AuthException(Code.PIN_NOT_CONFIGURED,
                    "Create a movement PIN in Profile > Security before confirming operations.");
        }
        Instant now = clock.instant();
        expireLock(state, now);
        if (state.lockedUntil != null) {
            throw locked(state.lockedUntil, now);
        }
        if (PinHasher.matches(pin, state.pin)) {
            state.failures = 0;
            return;
        }
        state.failures++;
        if (state.failures >= maxFailedAttempts) {
            state.failures = 0;
            state.lockedUntil = now.plus(lockDuration);
            throw locked(state.lockedUntil, now);
        }
        int remaining = maxFailedAttempts - state.failures;
        throw new AuthException(Code.PIN_INCORRECT, "Incorrect PIN. " + remaining + " attempt(s) left.",
                Map.of("remainingAttempts", remaining));
    }

    private static void expireLock(PinState state, Instant now) {
        if (state.lockedUntil != null && !now.isBefore(state.lockedUntil)) {
            state.lockedUntil = null;
        }
    }

    private static AuthException locked(Instant until, Instant now) {
        long seconds = secondsUntil(until, now);
        return new AuthException(Code.PIN_LOCKED,
                "Too many incorrect PINs. Try again in " + seconds + " second(s).",
                Map.of("retryAfterSeconds", seconds));
    }

    private static long secondsUntil(Instant until, Instant now) {
        return Math.max(1, (Duration.between(now, until).toMillis() + 999) / 1000);
    }

    private PinState stateOf(UUID accountId) {
        return states.computeIfAbsent(accountId, id -> new PinState());
    }

    private static void requireNewPin(char[] pin, char[] confirmation) {
        requireFormat(pin);
        if (confirmation == null || !Arrays.equals(pin, confirmation)) {
            throw new AuthException(Code.PIN_CONFIRMATION_MISMATCH, "The PIN and its confirmation do not match.");
        }
        if (isWeak(pin)) {
            throw new AuthException(Code.WEAK_PIN,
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
        // Bloqueia blocos repetidos (121212, 123123) e três pares de dígitos (112233).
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
