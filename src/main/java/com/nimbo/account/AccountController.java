package com.nimbo.account;

import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@RestController
public class AccountController {
    private final AccountRepository accountRepository;

    public AccountController(AccountRepository accountRepository) {
        this.accountRepository = accountRepository;
    }

    @PostMapping("/accounts")
    public UUID createAccount() {
        Account account = new Account(0);
        accountRepository.save(account);
        return account.getAccountId();
    }

    @GetMapping("/accounts/{accountId}")
    public ResponseEntity<Integer> getBalance(@PathVariable("accountId") UUID accountId) {
        Account account = accountRepository.findById(accountId);
        if (account == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(account.getBalanceCents());
    }

    @PostMapping("/accounts/{accountId}/deposits")
    public Transaction deposit(@PathVariable("accountId") UUID accountId,
                               @RequestBody DepositRequest request) {
        return findOrThrow(accountId).deposit(requireAmount(request.amountCents()));
    }

    @PostMapping("/accounts/{accountId}/withdrawals")
    public Transaction withdraw(@PathVariable("accountId") UUID accountId,
                                @RequestBody WithdrawalRequest request) {
        return findOrThrow(accountId).withdraw(requireAmount(request.amountCents()));
    }

    @PostMapping("/transfers")
    public Transaction transfer(@RequestBody TransferRequest request) {
        if (request.fromAccountId() == null || request.toAccountId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "fromAccountId and toAccountId are required.");
        }
        int amountCents = requireAmount(request.amountCents());
        // Verifica se as duas contas existem antes de realizar a transferência.
        Account from = findOrThrow(request.fromAccountId());
        Account to = findOrThrow(request.toAccountId());
        return from.transferTo(to, amountCents);
    }

    @GetMapping("/accounts/{accountId}/statement")
    public Statement statement(@PathVariable("accountId") UUID accountId) {
        return findOrThrow(accountId).statement();
    }

    private Account findOrThrow(UUID accountId) {
        Account account = accountRepository.findById(accountId);
        if (account == null) {
            throw new AccountNotFoundException(accountId);
        }
        return account;
    }

    private static int requireAmount(Integer amountCents) {
        if (amountCents == null) {
            throw new InvalidAmountException("amountCents is required.");
        }
        return amountCents;
    }

    // Integer permite identificar quando o valor não foi informado.
    public record DepositRequest(Integer amountCents) {
    }

    public record WithdrawalRequest(Integer amountCents) {
    }

    public record TransferRequest(UUID fromAccountId, UUID toAccountId, Integer amountCents) {
    }
}
