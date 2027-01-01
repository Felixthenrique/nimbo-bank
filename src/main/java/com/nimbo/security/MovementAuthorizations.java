package com.nimbo.security;

import com.nimbo.security.AuthException.Code;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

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

/**
 * Random, single-use, short-lived movement authorization tokens bound to a {@link MovementIntent}.
 *
 * <p>Only the SHA-256 token hash is retained. Consumption marks the token as used via {@code
 * compareAndSet} before any further checks: only one concurrent request with the same token can
 * succeed, and presenting it for another operation invalidates it.
 *
 * <p>Tokens are intentionally kept in memory, expire after two minutes by default, and are
 * invalidated by a server restart. The user can simply confirm again.
 */
@Component
public class MovementAuthorizations {

    // Header carrying the token on routes that require movement confirmation.
    public static final String HEADER = "X-Nimbo-Authorization";

    private static final int TOKEN_BYTES = 32;
    // Retain expired records briefly so requests can distinguish used from expired tokens.
    private static final Duration RETENTION = Duration.ofMinutes(10);

    private final SecureRandom random = new SecureRandom();
    private final Map<String, Grant> grants = new ConcurrentHashMap<>();
    private final Clock clock;
    private final Duration ttl;

    private final SessionScope sessionScope;
    private final RecentPurchaseAccess recentPurchaseAccess;

    // Unit tests outside an HTTP request use a fixed SessionScope value.
    public MovementAuthorizations(Clock clock, SecurityProperties properties) {
        this(clock, properties, new SessionScope());
    }

    public MovementAuthorizations(
            Clock clock, SecurityProperties properties, SessionScope sessionScope) {
        this(clock, properties, sessionScope, null);
    }

    @Autowired
    MovementAuthorizations(
            Clock clock,
            SecurityProperties properties,
            SessionScope sessionScope,
            RecentPurchaseAccess recentPurchaseAccess) {
        this.clock = clock;
        this.ttl = properties.authorizationTtl();
        this.sessionScope = sessionScope;
        this.recentPurchaseAccess = recentPurchaseAccess;
    }

    public record Issued(String token, Instant expiresAt) {
        // The token stays out of logs and error messages.
        @Override
        public String toString() {
            return "Issued[token=***, expiresAt=" + expiresAt + "]";
        }
    }

    // scope: the login session that confirmed the operation; only that session can use the token.
    private record Grant(
            MovementIntent intent,
            Instant expiresAt,
            AtomicBoolean used,
            String scope,
            String purchasePinVersion) {}

    Issued issue(MovementIntent intent) {
        return issue(intent, clock.instant().plus(ttl), null);
    }

    Issued issueRecentPurchase(MovementIntent intent) {
        if (intent.kind() != MovementIntent.Kind.CARD_PURCHASE || intent.toAccountId() == null) {
            throw new AuthException(
                    Code.INVALID_OPERATION,
                    "Recent access is only available for catalog purchases.");
        }
        RecentPurchaseAccess.Grant grant =
                recentPurchaseAccess == null
                        ? null
                        : recentPurchaseAccess.current(intent.sourceAccountId());
        if (grant == null) {
            throw new AuthException(
                    Code.RECENT_PURCHASE_REQUIRED, "Confirm a purchase with the PIN first.");
        }
        Instant expiry = clock.instant().plus(ttl);
        if (grant.expiresAt().isBefore(expiry)) expiry = grant.expiresAt();
        return issue(intent, expiry, grant.pinVersion());
    }

    private Issued issue(MovementIntent intent, Instant expiresAt, String purchasePinVersion) {
        purgeOld();
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        grants.put(
                digest(token),
                new Grant(
                        intent,
                        expiresAt,
                        new AtomicBoolean(),
                        sessionScope.current(),
                        purchasePinVersion));
        return new Issued(token, expiresAt);
    }

    /**
     * Consumes the token for this movement or throws {@link AuthException}. Call before modifying
     * the balance; an exception means the movement was not executed.
     */
    public String consume(String token, MovementIntent intent) {
        if (token == null || token.isBlank()) {
            throw new AuthException(
                    Code.AUTHORIZATION_REQUIRED,
                    "This operation moves money out of the account and needs a confirmation. "
                            + "Confirm it with the PIN or the device and send the token in the "
                            + HEADER
                            + " header.");
        }
        Grant grant = grants.get(digest(token.strip()));
        if (grant == null) {
            throw new AuthException(
                    Code.AUTHORIZATION_INVALID, "The confirmation token is not valid.");
        }
        if (!grant.used().compareAndSet(false, true)) {
            throw new AuthException(
                    Code.AUTHORIZATION_ALREADY_USED,
                    "This confirmation was already used. Confirm the operation again.");
        }
        if (!clock.instant().isBefore(grant.expiresAt())) {
            throw new AuthException(
                    Code.AUTHORIZATION_EXPIRED,
                    "The confirmation expired. Confirm the operation again.");
        }
        if (!grant.intent().equals(intent)) {
            throw new AuthException(
                    Code.AUTHORIZATION_MISMATCH,
                    "The confirmation was issued for a different operation (account, recipient,"
                        + " amount or description). Nothing was sent. Confirm the operation"
                        + " again.");
        }
        // Check the session last to preserve existing error codes. A token from another session or
        // before
        // logout or a new login is already consumed and rejected as invalid.
        if (!grant.scope().equals(sessionScope.current())) {
            throw new AuthException(
                    Code.AUTHORIZATION_INVALID, "The confirmation token is not valid.");
        }
        if (grant.purchasePinVersion() != null) {
            RecentPurchaseAccess.Grant recent =
                    recentPurchaseAccess.current(intent.sourceAccountId());
            if (recent == null || !recent.pinVersion().equals(grant.purchasePinVersion())) {
                throw new AuthException(
                        Code.RECENT_PURCHASE_REQUIRED,
                        "Recent purchase access ended. Confirm with the PIN.");
            }
        }
        return grant.scope();
    }

    private void purgeOld() {
        Instant limit = clock.instant().minus(RETENTION);
        grants.values().removeIf(grant -> grant.expiresAt().isBefore(limit));
    }

    private static String digest(String token) {
        try {
            byte[] hash =
                    MessageDigest.getInstance("SHA-256")
                            .digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
