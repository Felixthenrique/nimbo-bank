package com.nimbo.pix;

import com.nimbo.account.AccountService;
import com.nimbo.pix.PixException.Code;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Stores Pix keys in PostgreSQL, indexed by their canonical values.
 *
 * <p>The database's {@code UNIQUE} constraint guarantees uniqueness across accounts: only one
 * concurrent registration of the same value succeeds. The account's row is locked ({@code FOR
 * UPDATE}) before checking its key limit so concurrent requests cannot exceed it.
 *
 * <p>A duplicate value does not raise a SQL error (see {@link
 * PixKeyRepository#insertIfValueIsFree}), allowing the caller to try another value within the same
 * transaction without triggering rollback.
 */
@Component
public class PixKeyRegistry {

    // Same key-count limit as real Pix for individuals.
    public static final int MAX_KEYS_PER_ACCOUNT = 5;

    private final PixKeyRepository keys;
    private final AccountService accounts;

    public PixKeyRegistry(PixKeyRepository keys, AccountService accounts) {
        this.keys = keys;
        this.accounts = accounts;
    }

    @Transactional
    public PixKey register(UUID accountId, PixKeyType type, String canonicalValue) {
        return tryRegister(accountId, type, canonicalValue)
                .orElseThrow(
                        () -> {
                            String owner =
                                    find(canonicalValue)
                                                    .map(PixKey::accountId)
                                                    .filter(accountId::equals)
                                                    .isPresent()
                                            ? "this account"
                                            : "another account";
                            return new PixException(
                                    Code.PIX_KEY_ALREADY_REGISTERED,
                                    "This Pix key is already registered to " + owner + ".");
                        });
    }

    /**
     * Like {@link #register}, but returns empty when the value is already in use instead of
     * throwing. Still throws {@code PIX_KEY_LIMIT_REACHED} when the account is at its key limit.
     */
    @Transactional
    public Optional<PixKey> tryRegister(UUID accountId, PixKeyType type, String canonicalValue) {
        lockBelowLimit(accountId);
        PixKey key = new PixKey(UUID.randomUUID(), type, canonicalValue, now(), accountId);
        return insert(key) ? Optional.of(key) : Optional.empty();
    }

    /** Generates a random key (UUID) on the server and registers it for this account. */
    @Transactional
    public PixKey registerRandom(UUID accountId) {
        lockBelowLimit(accountId);
        while (true) {
            PixKey key =
                    new PixKey(
                            UUID.randomUUID(),
                            PixKeyType.RANDOM,
                            UUID.randomUUID().toString(),
                            now(),
                            accountId);
            if (insert(key)) {
                return key;
            }
        }
    }

    @Transactional(readOnly = true)
    public List<PixKey> keysOf(UUID accountId) {
        return keys.findByAccountIdOrderByCreatedAtAscValueAsc(accountId).stream()
                .map(StoredPixKey::toPixKey)
                .toList();
    }

    @Transactional(readOnly = true)
    public Optional<PixKey> find(String canonicalValue) {
        return keys.findByValue(canonicalValue).map(StoredPixKey::toPixKey);
    }

    @Transactional
    public void remove(UUID accountId, UUID keyId) {
        accounts.lockForRelatedChanges(accountId);
        if (keys.deleteOwnKey(accountId, keyId) == 0) {
            throw new PixException(
                    Code.PIX_KEY_NOT_FOUND, "Pix key " + keyId + " was not found on this account.");
        }
    }

    // Lock the account until transaction completion and check the limit while holding the lock.
    private void lockBelowLimit(UUID accountId) {
        accounts.lockForRelatedChanges(accountId);
        if (keys.countByAccountId(accountId) >= MAX_KEYS_PER_ACCOUNT) {
            throw new PixException(
                    Code.PIX_KEY_LIMIT_REACHED,
                    "An account can have at most " + MAX_KEYS_PER_ACCOUNT + " Pix keys.");
        }
    }

    private boolean insert(PixKey key) {
        return keys.insertIfValueIsFree(
                        key.keyId(),
                        key.accountId(),
                        key.type().name(),
                        key.value(),
                        key.createdAt())
                == 1;
    }

    // Use PostgreSQL's microsecond precision to keep registration and listing timestamps identical.
    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }
}
