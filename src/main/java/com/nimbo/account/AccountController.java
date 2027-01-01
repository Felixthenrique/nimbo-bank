package com.nimbo.account;

import com.nimbo.auth.CurrentUser;
import com.nimbo.demo.PublicDemoQuota;
import com.nimbo.security.MovementAuthorizations;
import com.nimbo.security.MovementIntent;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

/**
 * Account routes. Spring Security permits only the session that owns the path account ({@code
 * /accounts/{accountId}/**}); {@code POST /transfers} also requires the source in the request body
 * to belong to the session. The destination may be any other account.
 *
 * <p>Withdrawals and transfers debit the account and require authorization from a PIN or device
 * confirmation bound to the exact operation. Test credits, balances, and statements remain
 * available without that confirmation.
 *
 * <p>The controller validates the input, checks account existence, and consumes the token. {@link
 * AccountService} executes the movement transactionally.
 */
@RestController
public class AccountController {
    private final AccountService accountService;
    private final MovementAuthorizations authorizations;
    private final MovementIdempotency idempotency;
    private final SimulationFunds funds;
    private final PublicDemoQuota publicQuota;

    public AccountController(
            AccountService accountService,
            MovementAuthorizations authorizations,
            MovementIdempotency idempotency,
            SimulationFunds funds,
            PublicDemoQuota publicQuota) {
        this.accountService = accountService;
        this.authorizations = authorizations;
        this.idempotency = idempotency;
        this.funds = funds;
        this.publicQuota = publicQuota;
    }

    /**
     * Legacy unauthenticated route for creating standalone accounts. New accounts can only be
     * created through registration ({@code POST /auth/register}), together with a sign-in; this
     * endpoint creates nothing.
     */
    @PostMapping("/accounts")
    public ResponseEntity<ProblemDetail> createAccount() {
        ProblemDetail problem =
                ProblemDetail.forStatusAndDetail(
                        HttpStatus.GONE,
                        "Accounts are created by POST /auth/register, together with their"
                            + " sign-in.");
        problem.setProperty("code", "ACCOUNT_CREATION_MOVED");
        return ResponseEntity.status(HttpStatus.GONE)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }

    @GetMapping("/accounts/{accountId}")
    public ResponseEntity<Integer> getBalance(@PathVariable("accountId") UUID accountId) {
        return accountService
                .balance(accountId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PostMapping("/accounts/{accountId}/deposits")
    public Transaction deposit(
            @PathVariable("accountId") UUID accountId,
            @RequestHeader(value = MovementIdempotency.HEADER, required = false) String key,
            @RequestBody DepositRequest request) {
        // Manual credits are no longer offered in the UI and are also rejected by the API.
        // Only integration tests using a local _test database may prepare deterministic scenarios.
        if (!funds.allowsManualCredit()) {
            throw new OperationRejectedException(
                    OperationRejectedException.Reason.TEST_CREDIT_DISABLED,
                    "Manual test credit is disabled. The initial balance is assigned at"
                        + " registration.");
        }
        if (request.amountCents() == null) {
            // Preserve the existing error precedence: an unknown account (404) takes priority over
            // a missing amount (400).
            requireExists(accountId);
        }
        int amount = requireAmount(request.amountCents());
        return idempotency.execute(
                accountId,
                key,
                new DepositRequest(amount),
                () -> accountService.deposit(accountId, amount));
    }

    @PostMapping("/accounts/{accountId}/withdrawals")
    public Transaction withdraw(
            @PathVariable("accountId") UUID accountId,
            @RequestHeader(value = MovementAuthorizations.HEADER, required = false) String token,
            @RequestHeader(value = MovementIdempotency.HEADER, required = false) String key,
            @RequestBody WithdrawalRequest request) {
        // Reject invalid data first; consume the token only for a well-formed operation.
        MovementIntent intent = MovementIntent.withdrawal(accountId, request.amountCents());
        requireExists(accountId);
        return idempotency.execute(
                accountId,
                key,
                intent,
                () -> {
                    authorizations.consume(token, intent);
                    return accountService.withdraw(accountId, intent.amountCents());
                });
    }

    @PostMapping("/transfers")
    public Transaction transfer(
            @RequestHeader(value = MovementAuthorizations.HEADER, required = false) String token,
            @RequestHeader(value = MovementIdempotency.HEADER, required = false) String key,
            @RequestBody TransferRequest request) {
        if (request.fromAccountId() == null || request.toAccountId() == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "fromAccountId and toAccountId are required.");
        }
        // Transfers may originate only from the caller's account. Another person's account and an
        // unknown account both receive 403.
        if (!request.fromAccountId().equals(CurrentUser.require().accountId())) {
            throw new AccessDeniedException("You cannot access this account.");
        }
        MovementIntent intent =
                MovementIntent.transfer(
                        request.fromAccountId(), request.toAccountId(), request.amountCents());
        // Verify both accounts exist before consuming the token.
        requireExists(request.fromAccountId());
        requireExists(request.toAccountId());
        // The token must have been issued for this source account, destination, and amount.
        return idempotency.execute(
                request.fromAccountId(),
                key,
                intent,
                () -> {
                    authorizations.consume(token, intent);
                    return accountService.transfer(
                            request.fromAccountId(),
                            request.toAccountId(),
                            intent.amountCents(),
                            TransferNote.NONE);
                });
    }

    /**
     * Securely retrieves a confirmed movement by its original identifier without requiring another
     * confirmation or moving money again.
     */
    @GetMapping("/accounts/{accountId}/movements/{requestId}")
    public MovementStatus movementStatus(
            @PathVariable("accountId") UUID accountId, @PathVariable("requestId") UUID requestId) {
        return idempotency
                .confirmedResult(accountId, requestId)
                .map(receipt -> new MovementStatus("COMPLETED", receipt))
                .orElseGet(() -> new MovementStatus("UNCONFIRMED", null));
    }

    public record MovementStatus(String status, Transaction receipt) {}

    @GetMapping("/accounts/{accountId}/statement")
    public Statement statement(@PathVariable("accountId") UUID accountId) {
        if (publicQuota.enabled()) {
            throw new ResponseStatusException(
                    HttpStatus.GONE, "Use the paginated statement endpoint in the public demo.");
        }
        return accountService.statement(accountId);
    }

    @GetMapping("/accounts/{accountId}/statement/page")
    public StatementPage statementPage(
            @PathVariable("accountId") UUID accountId,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "50") int limit,
            @org.springframework.web.bind.annotation.RequestParam(required = false) UUID before,
            @org.springframework.web.bind.annotation.RequestParam(required = false)
                    java.time.Instant from,
            @org.springframework.web.bind.annotation.RequestParam(required = false)
                    java.time.Instant until,
            @org.springframework.web.bind.annotation.RequestParam(required = false) String q) {
        return accountService.statementPage(accountId, before, from, until, q, limit);
    }

    private void requireExists(UUID accountId) {
        accountService.requireExisting(accountId);
    }

    private static int requireAmount(Integer amountCents) {
        if (amountCents == null) {
            throw new InvalidAmountException("amountCents is required.");
        }
        return amountCents;
    }

    // Use Integer to distinguish a missing value from zero.
    public record DepositRequest(Integer amountCents) {}

    public record WithdrawalRequest(Integer amountCents) {}

    public record TransferRequest(UUID fromAccountId, UUID toAccountId, Integer amountCents) {}
}
