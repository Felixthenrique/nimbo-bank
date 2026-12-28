package com.nimbo.account;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Uma intenção confirmada pode ser enviada novamente sem movimentar o saldo duas vezes. */
@Service
public class MovementIdempotency {
    public static final String HEADER = "Idempotency-Key";
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public MovementIdempotency(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    private record Saved(String hash, String response) {}

    public static final class Failure extends RuntimeException {
        private final HttpStatus status;
        private final String code;
        Failure(HttpStatus status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }
        public HttpStatus status() { return status; }
        public String code() { return code; }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Transaction execute(UUID accountId, String rawKey, Object intent, Supplier<Transaction> movement) {
        UUID key = parseKey(rawKey);
        String hash = fingerprint(intent);

        // Uma trava transacional por conta/chave impede duas execuções concorrentes, inclusive
        // entre JVMs. Não travamos contas aqui: AccountService mantém a ordem global de suas travas.
        jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))",
                rs -> null, accountId + ":" + key);
        List<Saved> rows = jdbc.query("""
                select request_hash, response_json from movement_idempotency
                where account_id = ? and idempotency_key = ?
                """, (rs, n) -> new Saved(rs.getString(1), rs.getString(2)), accountId, key);
        if (!rows.isEmpty()) {
            Saved saved = rows.getFirst();
            if (!saved.hash().equals(hash)) {
                throw new Failure(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT",
                        "This idempotency key belongs to a different movement.");
            }
            return decode(saved.response());
        }

        // A autorização é consumida só para uma movimentação nova. O resultado e o extrato
        // participam da mesma transação; uma falha antes do commit desfaz tudo.
        Transaction result = movement.get();
        jdbc.update("""
                insert into movement_idempotency
                    (account_id, idempotency_key, request_hash, response_json, transaction_id)
                values (?, ?, ?, ?, ?)
                """, accountId, key, hash, encode(result), result.transactionId());
        return result;
    }

    /**
     * Consulta apenas o resultado confirmado da própria conta. Ausência de registro não
     * significa falha definitiva: a requisição original pode estar em andamento.
     */
    @Transactional(readOnly = true)
    public Optional<Transaction> confirmedResult(UUID accountId, UUID key) {
        List<String> rows = jdbc.query("""
                select response_json from movement_idempotency
                where account_id = ? and idempotency_key = ?
                """, (rs, n) -> rs.getString(1), accountId, key);
        return rows.stream().findFirst().map(this::decode);
    }

    private Transaction decode(String response) {
        try {
            return json.readValue(response, Transaction.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored movement response is invalid", e);
        }
    }

    private UUID parseKey(String rawKey) {
        if (rawKey != null) {
            try {
                UUID key = UUID.fromString(rawKey);
                if (key.toString().equalsIgnoreCase(rawKey)) return key;
            } catch (IllegalArgumentException ignored) {
                // A mesma resposta vale para formato ausente ou inválido.
            }
        }
        throw new Failure(HttpStatus.BAD_REQUEST, "IDEMPOTENCY_KEY_REQUIRED",
                "Send a UUID in the Idempotency-Key header.");
    }

    private String fingerprint(Object intent) {
        try {
            // Inclui o tipo da intenção e os dados normalizados; não inclui o PIN nem o token.
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(encode(intent).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize movement", e);
        }
    }
}
