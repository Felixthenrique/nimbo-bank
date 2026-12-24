package com.nimbo.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.nimbo.security.AuthException.Code;
import com.nimbo.security.PinHasher.PinHash;

/**
 * PIN de movimentação (6 dígitos, fictício) de cada conta, guardado no PostgreSQL só como hash
 * PBKDF2 com salt aleatório, junto do contador de tentativas falhas e do fim do bloqueio.
 *
 * <p>Cada conferência trava a linha do PIN ({@code SELECT ... FOR UPDATE}). Assim, tentativas
 * simultâneas com PIN errado são contadas uma a uma e nunca passam do limite, mesmo com mais de
 * uma instância do servidor. Ao atingir o limite, a conta fica bloqueada por um tempo curto.
 *
 * <p>Um PIN errado precisa gravar a tentativa e ainda assim responder com erro. Por isso a
 * conferência roda num {@link TransactionTemplate} que devolve o erro em vez de lançá-lo: a
 * transação é confirmada com o contador novo e só depois o erro é lançado.
 *
 * <p>Não existe "esqueci o PIN": o simulador não tem login, então ninguém consegue provar que é
 * o dono da conta sem o PIN atual. A troca exige o PIN atual. Como o PIN fica gravado, reiniciar o
 * servidor não permite cadastrar outro.
 */
@Service
public class PinService {

    private final PinHasher hasher;
    private final Clock clock;
    private final int maxFailedAttempts;
    private final Duration lockDuration;
    private final PinCredentialRepository pins;
    private final TransactionTemplate transaction;

    public PinService(SecurityProperties properties, Clock clock, PinCredentialRepository pins,
                      PlatformTransactionManager transactionManager) {
        this.hasher = new PinHasher(properties.pinIterations());
        this.clock = clock;
        this.maxFailedAttempts = properties.maxFailedAttempts();
        this.lockDuration = properties.lockDuration();
        this.pins = pins;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public record PinStatus(boolean configured, boolean locked, Long retryAfterSeconds, int remainingAttempts) {
    }

    public PinStatus status(UUID accountId) {
        Instant now = clock.instant();
        return pins.findById(accountId)
                .map(pin -> {
                    boolean locked = isLocked(pin, now);
                    return new PinStatus(true, locked, locked ? secondsUntil(pin.lockedUntil(), now) : null,
                            locked ? 0 : maxFailedAttempts - pin.failedAttempts());
                })
                .orElseGet(() -> new PinStatus(false, false, null, maxFailedAttempts));
    }

    public boolean isConfigured(UUID accountId) {
        return pins.existsById(accountId);
    }

    /** Cadastro inicial: só funciona uma vez por conta, mesmo com pedidos simultâneos. */
    public void register(UUID accountId, char[] pin, char[] confirmation) {
        try {
            requireNewPin(pin, confirmation);
            PinHash hash = hasher.hash(pin);
            Integer inserted = transaction.execute(status ->
                    pins.insertIfAbsent(accountId, hash.salt(), hash.iterations(), hash.hash()));
            if (inserted == null || inserted == 0) {
                throw new AuthException(Code.PIN_ALREADY_CONFIGURED,
                        "This account already has a PIN. Change it with the current PIN.");
            }
        } finally {
            wipe(pin, confirmation);
        }
    }

    /** Troca o PIN. O PIN atual é conferido com as mesmas regras de tentativas e bloqueio. */
    public void change(UUID accountId, char[] currentPin, char[] newPin, char[] confirmation) {
        try {
            requireNewPin(newPin, confirmation);
            requireFormat(currentPin);
            PinHash next = hasher.hash(newPin);
            throwIfPresent(transaction.execute(status -> {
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

    /** Confere o PIN; um erro conta como tentativa falha. O array é apagado ao final. */
    public void verify(UUID accountId, char[] pin) {
        try {
            requireFormat(pin);
            throwIfPresent(transaction.execute(status -> check(pins.findForUpdate(accountId).orElse(null), pin)));
        } finally {
            wipe(pin);
        }
    }

    /**
     * Confere o PIN com a linha já travada e atualiza o contador. Devolve o erro (para ser lançado
     * depois do commit) ou null se o PIN estiver certo.
     */
    private AuthException check(PinCredential stored, char[] pin) {
        if (stored == null) {
            return new AuthException(Code.PIN_NOT_CONFIGURED,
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
        return new AuthException(Code.PIN_INCORRECT, "Incorrect PIN. " + remaining + " attempt(s) left.",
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
        return new AuthException(Code.PIN_LOCKED,
                "Too many incorrect PINs. Try again in " + seconds + " second(s).",
                Map.of("retryAfterSeconds", seconds));
    }

    private static long secondsUntil(Instant until, Instant now) {
        return Math.max(1, (Duration.between(now, until).toMillis() + 999) / 1000);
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
