package com.nimbo.account;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Movimentações persistidas. Cada método é uma transação do PostgreSQL: o saldo novo e os
 * lançamentos do extrato são gravados juntos ou nada é gravado.
 *
 * <p>Antes de aplicar as regras de {@link Account}, as contas envolvidas são travadas com
 * {@code SELECT ... FOR UPDATE}, sempre em ordem crescente de ID. Com a ordem fixa, duas
 * transferências opostas (A→B e B→A) não entram em deadlock, e nenhuma operação lê um saldo que
 * outra ainda vai mudar (sem atualizações perdidas).
 */
@Service
public class AccountService {

    private final AccountRepository accounts;
    private final LedgerEntryRepository ledger;
    private final SimulationFunds funds;

    public AccountService(AccountRepository accounts, LedgerEntryRepository ledger, SimulationFunds funds) {
        this.accounts = accounts;
        this.ledger = ledger;
        this.funds = funds;
    }

    /** Capital de abertura imutável, sem confundir transferências ou crédito contratado com renda. */
    @Transactional(readOnly = true)
    public int openingBalanceCents(UUID accountId) {
        requireExisting(accountId);
        return ledger.findInitialAmount(accountId).orElse(SimulationFunds.MIN_INITIAL_CENTS);
    }

    /** Lançamento do módulo de crédito na mesma transação que a dívida; não é uma rota pública. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Transaction creditMovement(UUID accountId, TransactionType type, int cents, String description) {
        Account account = accounts.requireForUpdate(accountId);
        Transaction movement = account.creditMovement(type, cents, description);
        ledger.saveAndFlush(new LedgerEntry(accountId, null, movement));
        return movement;
    }

    /** Abre destinatários fictícios sem login, com saldo zero. */
    @Transactional
    public AccountReference open(String holderName) {
        return reference(accounts.save(new Account(0, holderName)));
    }

    /** Abre a conta de um usuário e registra o saldo inicial no próprio extrato, atomicamente. */
    @Transactional
    public AccountReference openRegistered(String holderName) {
        int initialCents = funds.initialBalanceCents();
        Account account = accounts.saveAndFlush(new Account(0, holderName));
        if (initialCents > 0) {
            Transaction initial = account.creditInitialBalance(initialCents);
            ledger.saveAndFlush(new LedgerEntry(account.getAccountId(), null, initial));
        }
        return reference(account);
    }

    private static AccountReference reference(Account account) {
        return new AccountReference(account.getAccountId(), account.getHolderName());
    }

    /** Confere a existência sem entregar acesso à entidade ou ao repositório. */
    @Transactional(readOnly = true)
    public void requireExisting(UUID accountId) {
        if (!accounts.existsById(accountId)) {
            throw new AccountNotFoundException(accountId);
        }
    }

    @Transactional(readOnly = true)
    public String holderName(UUID accountId) {
        return accounts.require(accountId).getHolderName();
    }

    /**
     * Serializa alterações relacionadas à conta, como o limite de chaves Pix. A trava precisa
     * participar da transação do chamador; não pode ser liberada antes da alteração.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockForRelatedChanges(UUID accountId) {
        accounts.requireForUpdate(accountId);
    }

    @Transactional(readOnly = true)
    public Optional<Integer> balance(UUID accountId) {
        return accounts.findById(accountId).map(Account::getBalanceCents);
    }

    @Transactional
    public Transaction deposit(UUID accountId, int amountCents) {
        Account account = accounts.requireForUpdate(accountId);
        Transaction entry = account.deposit(amountCents);
        ledger.saveAndFlush(new LedgerEntry(accountId, null, entry));
        return entry;
    }

    @Transactional
    public Transaction withdraw(UUID accountId, int amountCents) {
        Account account = accounts.requireForUpdate(accountId);
        Transaction entry = account.withdraw(amountCents);
        ledger.saveAndFlush(new LedgerEntry(accountId, null, entry));
        return entry;
    }

    /** Transfere entre contas e devolve o lançamento de saída (o da conta de origem). */
    @Transactional
    public Transaction transfer(UUID fromAccountId, UUID toAccountId, int amountCents, TransferNote note) {
        // Trava as duas linhas sempre na mesma ordem. Se for a mesma conta, a segunda busca devolve o
        // mesmo objeto e Account recusa com SELF_TRANSFER.
        boolean fromFirst = fromAccountId.compareTo(toAccountId) <= 0;
        Account first = accounts.requireForUpdate(fromFirst ? fromAccountId : toAccountId);
        Account second = accounts.requireForUpdate(fromFirst ? toAccountId : fromAccountId);
        Account from = fromFirst ? first : second;
        Account to = fromFirst ? second : first;

        Account.Transfer transfer = from.transfer(to, amountCents, note);
        // Débito antes do crédito: os dois lançamentos saem nesta transação, com o mesmo transactionId.
        ledger.save(new LedgerEntry(fromAccountId, toAccountId, transfer.debit()));
        ledger.saveAndFlush(new LedgerEntry(toAccountId, fromAccountId, transfer.credit()));
        return transfer.debit();
    }

    /**
     * Saldo e lançamentos lidos na mesma foto do banco (REPEATABLE READ): o último
     * {@code balanceAfterCents} sempre bate com o saldo, mesmo com transferências em andamento.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Statement statement(UUID accountId) {
        Account account = accounts.require(accountId);
        return new Statement(accountId, account.getHolderName(), account.getBalanceCents(),
                ledger.findByAccountIdOrderByEntryIdAsc(accountId).stream().map(LedgerEntry::toTransaction).toList());
    }
}
