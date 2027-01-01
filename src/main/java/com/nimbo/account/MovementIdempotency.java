package com.nimbo.account;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/** A confirmed operation can be retried without moving the balance twice. */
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

        public HttpStatus status() {
            return status;
        }

        public String code() {
            return code;
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Transaction execute(
            UUID accountId, String rawKey, Object intent, Supplier<Transaction> movement) {
        UUID key = parseKey(rawKey);
        String hash = fingerprint(intent);

        // A transaction-scoped lock for each account/key prevents concurrent execution, including
        // across JVMs. Do not lock accounts here: AccountService preserves their global lock order.
        jdbc.query(
                "select pg_advisory_xact_lock(hashtextextended(?, 0))",
                rs -> null,
                accountId + ":" + key);
        List<Saved> rows =
                jdbc.query(
                        """
                        select request_hash, response_json from movement_idempotency
                        where account_id = ? and idempotency_key = ?
                        """,
                        (rs, n) -> new Saved(rs.getString(1), rs.getString(2)),
                        accountId,
                        key);
        if (!rows.isEmpty()) {
            Saved saved = rows.getFirst();
            if (!saved.hash().equals(hash)) {
                throw new Failure(
                        HttpStatus.CONFLICT,
                        "IDEMPOTENCY_CONFLICT",
                        "This idempotency key belongs to a different movement.");
            }
            return decode(saved.response());
        }

        // Consume the authorization only for a new movement. The result and ledger entries
        // share the same transaction, so a failure before commit rolls everything back.
        Transaction result = movement.get();
        jdbc.update(
                """
                insert into movement_idempotency
                    (account_id, idempotency_key, request_hash, response_json, transaction_id)
                values (?, ?, ?, ?, ?)
                """,
                accountId,
                key,
                hash,
                encode(result),
                result.transactionId());
        return result;
    }

    /**
     * Retrieves only confirmed results belonging to the account. A missing record does not mean
     * definitive failure: the original request may still be running.
     */
    @Transactional(readOnly = true)
    public Optional<Transaction> confirmedResult(UUID accountId, UUID key) {
        List<String> rows =
                jdbc.query(
                        """
                        select response_json from movement_idempotency
                        where account_id = ? and idempotency_key = ?
                        """,
                        (rs, n) -> rs.getString(1),
                        accountId,
                        key);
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
                // Use the same response for a missing or malformed key.
            }
        }
        throw new Failure(
                HttpStatus.BAD_REQUEST,
                "IDEMPOTENCY_KEY_REQUIRED",
                "Send a UUID in the Idempotency-Key header.");
    }

    private String fingerprint(Object intent) {
        try {
            // Include the operation type and normalized parameters, but never the PIN or token.
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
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
