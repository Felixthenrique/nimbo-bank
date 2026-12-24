package com.nimbo.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.nimbo.security.AuthException.Code;

/**
 * Tokens de autorização de movimentação: aleatórios, de uso único, com validade curta e presos
 * a um {@link MovementIntent}.
 *
 * <p>Guardamos só o SHA-256 do token. O consumo marca o token como usado com um
 * {@code compareAndSet} antes de qualquer outra conferência: entre requisições simultâneas com o
 * mesmo token, só uma passa, e um token apresentado para outra operação também é queimado.
 *
 * <p>Os tokens ficam só em memória, de propósito: valem dois minutos e um reinício do servidor
 * os invalida. Quem estava confirmando só precisa confirmar de novo.
 */
@Component
public class MovementAuthorizations {

    // Header que leva o token nas rotas que tiram dinheiro da conta.
    public static final String HEADER = "X-Nimbo-Authorization";

    private static final int TOKEN_BYTES = 32;
    // Depois de vencido, o registro fica mais um pouco para responder "já usado" ou "expirado".
    private static final Duration RETENTION = Duration.ofMinutes(10);

    private final SecureRandom random = new SecureRandom();
    private final Map<String, Grant> grants = new ConcurrentHashMap<>();
    private final Clock clock;
    private final Duration ttl;

    private final SessionScope sessionScope;

    // Testes de unidade (fora de requisição): escopo fixo de SessionScope.
    public MovementAuthorizations(Clock clock, SecurityProperties properties) {
        this(clock, properties, new SessionScope());
    }

    @Autowired
    public MovementAuthorizations(Clock clock, SecurityProperties properties, SessionScope sessionScope) {
        this.clock = clock;
        this.ttl = properties.authorizationTtl();
        this.sessionScope = sessionScope;
    }

    public record Issued(String token, Instant expiresAt) {
        // O token não aparece em logs nem em mensagens de erro.
        @Override
        public String toString() {
            return "Issued[token=***, expiresAt=" + expiresAt + "]";
        }
    }

    // scope: sessão de login que confirmou; o token só é aceito na mesma sessão.
    private record Grant(MovementIntent intent, Instant expiresAt, AtomicBoolean used, String scope) {
    }

    Issued issue(MovementIntent intent) {
        purgeOld();
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant expiresAt = clock.instant().plus(ttl);
        grants.put(digest(token), new Grant(intent, expiresAt, new AtomicBoolean(), sessionScope.current()));
        return new Issued(token, expiresAt);
    }

    /**
     * Consome o token para esta movimentação ou lança {@link AuthException}. Deve ser chamado
     * antes de mexer no saldo; se lançar, nada foi executado.
     */
    public void consume(String token, MovementIntent intent) {
        if (token == null || token.isBlank()) {
            throw new AuthException(Code.AUTHORIZATION_REQUIRED,
                    "This operation moves money out of the account and needs a confirmation. "
                            + "Confirm it with the PIN or the device and send the token in the " + HEADER + " header.");
        }
        Grant grant = grants.get(digest(token.strip()));
        if (grant == null) {
            throw new AuthException(Code.AUTHORIZATION_INVALID, "The confirmation token is not valid.");
        }
        if (!grant.used().compareAndSet(false, true)) {
            throw new AuthException(Code.AUTHORIZATION_ALREADY_USED,
                    "This confirmation was already used. Confirm the operation again.");
        }
        if (!clock.instant().isBefore(grant.expiresAt())) {
            throw new AuthException(Code.AUTHORIZATION_EXPIRED,
                    "The confirmation expired. Confirm the operation again.");
        }
        if (!grant.intent().equals(intent)) {
            throw new AuthException(Code.AUTHORIZATION_MISMATCH,
                    "The confirmation was issued for a different operation (account, recipient, amount or "
                            + "description). Nothing was sent. Confirm the operation again.");
        }
        // Por último (as recusas acima mantêm os códigos de antes): token de outra sessão, ou de antes
        // de um logout/novo login, já foi queimado e é recusado como desconhecido.
        if (!grant.scope().equals(sessionScope.current())) {
            throw new AuthException(Code.AUTHORIZATION_INVALID, "The confirmation token is not valid.");
        }
    }

    private void purgeOld() {
        Instant limit = clock.instant().minus(RETENTION);
        grants.values().removeIf(grant -> grant.expiresAt().isBefore(limit));
    }

    private static String digest(String token) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
