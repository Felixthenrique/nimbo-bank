package com.nimbo.reserve;

import com.nimbo.account.AccountService;
import com.nimbo.account.MovementIdempotency;
import com.nimbo.account.Transaction;
import com.nimbo.account.TransactionType;
import com.nimbo.security.MovementAuthorizations;
import com.nimbo.security.MovementIntent;
import com.nimbo.security.MovementIntent.Kind;

import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/** Internal savings partition. There is no external investment or yield. */
@RestController
@RequestMapping("/accounts/{accountId}/reserve")
public class ReserveController {
    private final AccountService accounts;
    private final MovementIdempotency idempotency;
    private final MovementAuthorizations authorizations;

    public ReserveController(
            AccountService accounts,
            MovementIdempotency idempotency,
            MovementAuthorizations authorizations) {
        this.accounts = accounts;
        this.idempotency = idempotency;
        this.authorizations = authorizations;
    }

    @GetMapping
    public AccountService.ReserveBalance balance(@PathVariable UUID accountId) {
        return accounts.reserveBalance(accountId);
    }

    @PostMapping("/saves")
    public Transaction save(
            @PathVariable UUID accountId,
            @RequestBody Amount body,
            @RequestHeader(value = MovementIdempotency.HEADER, required = false) String key,
            @RequestHeader(value = MovementAuthorizations.HEADER, required = false) String token) {
        return move(accountId, body, key, token, Kind.RESERVE_SAVE, TransactionType.RESERVE_SAVE);
    }

    @PostMapping("/redemptions")
    public Transaction redeem(
            @PathVariable UUID accountId,
            @RequestBody Amount body,
            @RequestHeader(value = MovementIdempotency.HEADER, required = false) String key,
            @RequestHeader(value = MovementAuthorizations.HEADER, required = false) String token) {
        return move(
                accountId, body, key, token, Kind.RESERVE_REDEEM, TransactionType.RESERVE_REDEEM);
    }

    private Transaction move(
            UUID accountId,
            Amount body,
            String key,
            String token,
            Kind kind,
            TransactionType type) {
        MovementIntent intent = MovementIntent.reserve(accountId, kind, body.amountCents());
        accounts.requireExisting(accountId);
        return idempotency.execute(
                accountId,
                key,
                intent,
                () -> {
                    authorizations.consume(token, intent);
                    return accounts.reserveMovement(accountId, type, intent.amountCents());
                });
    }

    public record Amount(Integer amountCents) {}
}
