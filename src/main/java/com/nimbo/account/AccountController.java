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

import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;

import com.nimbo.auth.CurrentUser;
import com.nimbo.security.MovementAuthorizations;
import com.nimbo.security.MovementIntent;

/**
 * Rotas da conta. Todas exigem login: o Spring Security só deixa chegar aqui a sessão dona da conta
 * do caminho ({@code /accounts/{accountId}/**}); em {@code POST /transfers}, a conta de origem do
 * corpo precisa ser a da sessão. O destino da transferência pode ser outra conta qualquer.
 *
 * <p>Saque e transferência tiram dinheiro da conta e exigem a autorização emitida
 * pela confirmação (PIN ou aparelho), presa ao conteúdo exato da operação. Crédito de teste,
 * saldo e extrato continuam sem confirmação.
 *
 * <p>O controller valida a entrada, confere se as contas existem e gasta o token; a movimentação
 * em si é uma transação do {@link AccountService}.
 */
@RestController
public class AccountController {
    private final AccountRepository accountRepository;
    private final AccountService accountService;
    private final MovementAuthorizations authorizations;
    private final MovementIdempotency idempotency;
    private final SimulationFunds funds;

    public AccountController(AccountRepository accountRepository, AccountService accountService,
                             MovementAuthorizations authorizations, MovementIdempotency idempotency, SimulationFunds funds) {
        this.accountRepository = accountRepository;
        this.accountService = accountService;
        this.authorizations = authorizations;
        this.idempotency = idempotency;
        this.funds = funds;
    }

    /**
     * Rota antiga, sem login, que abria uma conta solta. Agora conta nova só nasce pelo cadastro
     * ({@code POST /auth/register}), já ligada a um login; aqui nada é criado.
     */
    @PostMapping("/accounts")
    public ResponseEntity<ProblemDetail> createAccount() {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.GONE,
                "Accounts are created by POST /auth/register, together with their sign-in.");
        problem.setProperty("code", "ACCOUNT_CREATION_MOVED");
        return ResponseEntity.status(HttpStatus.GONE).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(problem);
    }

    @GetMapping("/accounts/{accountId}")
    public ResponseEntity<Integer> getBalance(@PathVariable("accountId") UUID accountId) {
        return accountService.balance(accountId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PostMapping("/accounts/{accountId}/deposits")
    public Transaction deposit(@PathVariable("accountId") UUID accountId,
                               @RequestHeader(value = MovementIdempotency.HEADER, required = false) String key,
                               @RequestBody DepositRequest request) {
        // A interface não oferece mais créditos manuais, e a API também os recusa.
        // Apenas a suíte de integração, num banco _test, pode preparar cenários determinísticos.
        if (!funds.allowsManualCredit()) {
            throw new OperationRejectedException(OperationRejectedException.Reason.TEST_CREDIT_DISABLED,
                    "Manual test credit is disabled. The initial balance is assigned at registration.");
        }
        if (request.amountCents() == null) {
            // Mantém a ordem antiga dos erros: conta inexistente (404) vem antes de valor ausente (400).
            requireExists(accountId);
        }
        int amount = requireAmount(request.amountCents());
        return idempotency.execute(accountId, key, new DepositRequest(amount),
                () -> accountService.deposit(accountId, amount));
    }

    @PostMapping("/accounts/{accountId}/withdrawals")
    public Transaction withdraw(@PathVariable("accountId") UUID accountId,
                                @RequestHeader(value = MovementAuthorizations.HEADER, required = false) String token,
                                @RequestHeader(value = MovementIdempotency.HEADER, required = false) String key,
                                @RequestBody WithdrawalRequest request) {
        // Dados inválidos são recusados antes; o token só é gasto numa operação bem formada.
        MovementIntent intent = MovementIntent.withdrawal(accountId, request.amountCents());
        requireExists(accountId);
        return idempotency.execute(accountId, key, intent, () -> {
            authorizations.consume(token, intent);
            return accountService.withdraw(accountId, intent.amountCents());
        });
    }

    @PostMapping("/transfers")
    public Transaction transfer(@RequestHeader(value = MovementAuthorizations.HEADER, required = false) String token,
                                @RequestHeader(value = MovementIdempotency.HEADER, required = false) String key,
                                @RequestBody TransferRequest request) {
        if (request.fromAccountId() == null || request.toAccountId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "fromAccountId and toAccountId are required.");
        }
        // Só se transfere da própria conta. Mesma recusa (403) para conta de outra pessoa ou inexistente.
        if (!request.fromAccountId().equals(CurrentUser.require().accountId())) {
            throw new AccessDeniedException("You cannot access this account.");
        }
        MovementIntent intent = MovementIntent.transfer(request.fromAccountId(), request.toAccountId(),
                request.amountCents());
        // Verifica se as duas contas existem antes de gastar o token.
        requireExists(request.fromAccountId());
        requireExists(request.toAccountId());
        // O token precisa ter sido emitido para esta conta de origem, este destino e este valor.
        return idempotency.execute(request.fromAccountId(), key, intent, () -> {
            authorizations.consume(token, intent);
            return accountService.transfer(request.fromAccountId(), request.toAccountId(), intent.amountCents(),
                    TransferNote.NONE);
        });
    }

    /**
     * Consulta segura do resultado de uma movimentação pelo identificador original.
     * Não solicita outra confirmação e nunca movimenta saldo.
     */
    @GetMapping("/accounts/{accountId}/movements/{requestId}")
    public MovementStatus movementStatus(@PathVariable("accountId") UUID accountId,
                                         @PathVariable("requestId") UUID requestId) {
        return idempotency.confirmedResult(accountId, requestId)
                .map(receipt -> new MovementStatus("COMPLETED", receipt))
                .orElseGet(() -> new MovementStatus("UNCONFIRMED", null));
    }

    public record MovementStatus(String status, Transaction receipt) {
    }

    @GetMapping("/accounts/{accountId}/statement")
    public Statement statement(@PathVariable("accountId") UUID accountId) {
        return accountService.statement(accountId);
    }

    private void requireExists(UUID accountId) {
        if (!accountRepository.existsById(accountId)) {
            throw new AccountNotFoundException(accountId);
        }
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
