package com.nimbo.pix;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.nimbo.account.AccountService;
import com.nimbo.pix.PixException.Code;

/**
 * Cadastro das chaves Pix no PostgreSQL, indexado pelo valor canônico da chave.
 *
 * <p>A unicidade entre contas é garantida pela restrição {@code UNIQUE} do banco: em cadastros
 * simultâneos do mesmo valor, só um vence. O limite por conta é conferido com a linha da conta
 * travada ({@code FOR UPDATE}), para que dois cadastros paralelos não ultrapassem o máximo.
 *
 * <p>Conflito de valor não lança erro de SQL (ver {@link PixKeyRepository#insertIfValueIsFree}),
 * então quem chama pode tentar outro valor na mesma transação sem que ela seja desfeita.
 */
@Component
public class PixKeyRegistry {

    // Mesmo limite do Pix real para pessoa física.
    public static final int MAX_KEYS_PER_ACCOUNT = 5;

    private final PixKeyRepository keys;
    private final AccountService accounts;

    public PixKeyRegistry(PixKeyRepository keys, AccountService accounts) {
        this.keys = keys;
        this.accounts = accounts;
    }

    @Transactional
    public PixKey register(UUID accountId, PixKeyType type, String canonicalValue) {
        return tryRegister(accountId, type, canonicalValue).orElseThrow(() -> {
            String owner = find(canonicalValue).map(PixKey::accountId).filter(accountId::equals).isPresent()
                    ? "this account" : "another account";
            return new PixException(Code.PIX_KEY_ALREADY_REGISTERED,
                    "This Pix key is already registered to " + owner + ".");
        });
    }

    /**
     * Igual a {@link #register}, mas devolve vazio quando o valor já está em uso, em vez de lançar.
     * Ainda lança {@code PIX_KEY_LIMIT_REACHED} se a conta já tiver o máximo de chaves.
     */
    @Transactional
    public Optional<PixKey> tryRegister(UUID accountId, PixKeyType type, String canonicalValue) {
        lockBelowLimit(accountId);
        PixKey key = new PixKey(UUID.randomUUID(), type, canonicalValue, now(), accountId);
        return insert(key) ? Optional.of(key) : Optional.empty();
    }

    /** Gera uma chave aleatória (UUID) no servidor e a registra na conta. */
    @Transactional
    public PixKey registerRandom(UUID accountId) {
        lockBelowLimit(accountId);
        while (true) {
            PixKey key = new PixKey(UUID.randomUUID(), PixKeyType.RANDOM, UUID.randomUUID().toString(), now(),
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
            throw new PixException(Code.PIX_KEY_NOT_FOUND,
                    "Pix key " + keyId + " was not found on this account.");
        }
    }

    // Trava a conta até o fim da transação e confere o limite com a trava já obtida.
    private void lockBelowLimit(UUID accountId) {
        accounts.lockForRelatedChanges(accountId);
        if (keys.countByAccountId(accountId) >= MAX_KEYS_PER_ACCOUNT) {
            throw new PixException(Code.PIX_KEY_LIMIT_REACHED,
                    "An account can have at most " + MAX_KEYS_PER_ACCOUNT + " Pix keys.");
        }
    }

    private boolean insert(PixKey key) {
        return keys.insertIfValueIsFree(key.keyId(), key.accountId(), key.type().name(), key.value(),
                key.createdAt()) == 1;
    }

    // Microssegundos, a precisão do PostgreSQL: a resposta do cadastro e a listagem mostram o mesmo horário.
    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }
}
