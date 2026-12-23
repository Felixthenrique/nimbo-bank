package com.nimbo.pix;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

import com.nimbo.pix.PixException.Code;

/**
 * Cadastro em memória das chaves Pix, indexado pelo valor canônico da chave.
 *
 * <p>A unicidade entre contas vem do {@code putIfAbsent}: em cadastros simultâneos do mesmo valor,
 * só um vence. O limite por conta é conferido sob uma trava da própria conta, para que dois
 * cadastros paralelos não ultrapassem o máximo.
 */
@Component
public class PixKeyRegistry {

    // Mesmo limite do Pix real para pessoa física.
    public static final int MAX_KEYS_PER_ACCOUNT = 5;

    private final Map<String, PixKey> keysByValue = new ConcurrentHashMap<>();
    private final Map<UUID, Object> accountLocks = new ConcurrentHashMap<>();

    public PixKey register(UUID accountId, PixKeyType type, String canonicalValue) {
        synchronized (lockFor(accountId)) {
            ensureBelowLimit(accountId);
            PixKey key = new PixKey(UUID.randomUUID(), type, canonicalValue, Instant.now(), accountId);
            PixKey existing = keysByValue.putIfAbsent(canonicalValue, key);
            if (existing != null) {
                String owner = existing.accountId().equals(accountId) ? "this account" : "another account";
                throw new PixException(Code.PIX_KEY_ALREADY_REGISTERED,
                        "This Pix key is already registered to " + owner + ".");
            }
            return key;
        }
    }

    /** Gera uma chave aleatória (UUID) no servidor e a registra na conta. */
    public PixKey registerRandom(UUID accountId) {
        synchronized (lockFor(accountId)) {
            ensureBelowLimit(accountId);
            while (true) {
                PixKey key = new PixKey(UUID.randomUUID(), PixKeyType.RANDOM,
                        UUID.randomUUID().toString(), Instant.now(), accountId);
                if (keysByValue.putIfAbsent(key.value(), key) == null) {
                    return key;
                }
            }
        }
    }

    public List<PixKey> keysOf(UUID accountId) {
        return keysByValue.values().stream()
                .filter(key -> key.accountId().equals(accountId))
                .sorted(Comparator.comparing(PixKey::createdAt).thenComparing(PixKey::value))
                .toList();
    }

    public Optional<PixKey> find(String canonicalValue) {
        return Optional.ofNullable(keysByValue.get(canonicalValue));
    }

    public void remove(UUID accountId, UUID keyId) {
        synchronized (lockFor(accountId)) {
            PixKey key = keysOf(accountId).stream()
                    .filter(candidate -> candidate.keyId().equals(keyId))
                    .findFirst()
                    .orElseThrow(() -> new PixException(Code.PIX_KEY_NOT_FOUND,
                            "Pix key " + keyId + " was not found on this account."));
            keysByValue.remove(key.value(), key);
        }
    }

    private void ensureBelowLimit(UUID accountId) {
        if (keysOf(accountId).size() >= MAX_KEYS_PER_ACCOUNT) {
            throw new PixException(Code.PIX_KEY_LIMIT_REACHED,
                    "An account can have at most " + MAX_KEYS_PER_ACCOUNT + " Pix keys.");
        }
    }

    private Object lockFor(UUID accountId) {
        return accountLocks.computeIfAbsent(accountId, id -> new Object());
    }
}
