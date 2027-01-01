package com.nimbo.demo;

import com.nimbo.account.OperationRejectedException;
import com.nimbo.account.OperationRejectedException.Reason;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

/** Temporary accounts and their fictitious Pix destinations form an isolated ledger group. */
@Component
public class TemporaryDemoAccounts {
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public TemporaryDemoAccounts(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public void mark(UUID accountId, UUID demoId, Instant expiresAt) {
        jdbc.update(
                "insert into temporary_demo_accounts(account_id,demo_id,expires_at) values (?,?,?)",
                accountId,
                demoId,
                OffsetDateTime.ofInstant(expiresAt, ZoneOffset.UTC));
    }

    private record Scope(UUID demoId, Instant expiresAt) {}

    /** A temporary account may only transact within its own live demonstration. */
    public void requireCompatible(UUID source, UUID destination) {
        Map<UUID, Scope> scopes = new java.util.HashMap<>();
        jdbc.query(
                "select account_id,demo_id,expires_at from temporary_demo_accounts where account_id"
                    + " in (?,?)",
                (org.springframework.jdbc.core.RowCallbackHandler)
                        rs ->
                                scopes.put(
                                        rs.getObject(1, UUID.class),
                                        new Scope(
                                                rs.getObject(2, UUID.class),
                                                rs.getObject(3, OffsetDateTime.class).toInstant())),
                source,
                destination);
        if (scopes.isEmpty()) return;
        Scope a = scopes.get(source), b = scopes.get(destination);
        Instant now = clock.instant();
        if (a == null
                || b == null
                || !a.demoId().equals(b.demoId())
                || !now.isBefore(a.expiresAt())
                || !now.isBefore(b.expiresAt())) {
            throw new OperationRejectedException(
                    Reason.TEMPORARY_DEMO_ISOLATION,
                    "Temporary demonstrations transact only with their own fictitious recipients.");
        }
    }
}
