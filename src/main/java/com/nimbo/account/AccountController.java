package com.nimbo.account;

import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

import com.nimbo.security.MovementAuthorizations;
import com.nimbo.security.MovementIntent;

/**
 * Rotas da conta. Saque e transferência tiram dinheiro da conta e exigem a autorização emitida
 * pela confirmação (PIN ou aparelho), presa ao conteúdo exato da operação. Crédito de teste,
 * saldo e extrato continuam sem confirmação.
 */
@RestController
public class AccountController {
    private final AccountRepository accountRepository;
    private final MovementAuthorizations authorizations;

    public AccountController(AccountRepository accountRepository, MovementAuthorizations authorizations) {
        this.accountRepository = accountRepository;
        this.authorizations = authorizations;
    }

    @PostMapping("/accounts")
    public UUID createAccount() {
        // A resposta continua sendo só o UUID; o nome fictício aparece no extrato.
        Account account = new Account(0, FictitiousNames.next());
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
                                @RequestHeader(value = MovementAuthorizations.HEADER, required = false) String token,
                                @RequestBody WithdrawalRequest request) {
        // Dados inválidos são recusados antes; o token só é gasto numa operação bem formada.
        MovementIntent intent = MovementIntent.withdrawal(accountId, request.amountCents());
        Account account = findOrThrow(accountId);
        authorizations.consume(token, intent);
        return account.withdraw(intent.amountCents());
    }

    @PostMapping("/transfers")
    public Transaction transfer(@RequestHeader(value = MovementAuthorizations.HEADER, required = false) String token,
                                @RequestBody TransferRequest request) {
        if (request.fromAccountId() == null || request.toAccountId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "fromAccountId and toAccountId are required.");
        }
        MovementIntent intent = MovementIntent.transfer(request.fromAccountId(), request.toAccountId(),
                request.amountCents());
        // Verifica se as duas contas existem antes de realizar a transferência.
        Account from = findOrThrow(request.fromAccountId());
        Account to = findOrThrow(request.toAccountId());
        // O token precisa ter sido emitido para esta conta de origem, este destino e este valor.
        authorizations.consume(token, intent);
        return from.transferTo(to, intent.amountCents());
    }

    @GetMapping("/accounts/{accountId}/statement")
    public Statement statement(@PathVariable("accountId") UUID accountId) {
        return findOrThrow(accountId).statement();
    }

    private Account findOrThrow(UUID accountId) {
        return accountRepository.require(accountId);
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
