package com.nimbo.account;

import com.nimbo.demo.TemporaryDemoAccounts;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

/**
 * Persistent movements. Each method runs in a PostgreSQL transaction so the new balance and
 * statement entries are committed together or not at all.
 *
 * <p>Before applying {@link Account}'s rules, involved accounts are locked via {@code SELECT ...
 * FOR UPDATE} in ascending ID order. This consistent order prevents deadlocks between opposite
 * transfers (A→B and B→A) and prevents lost updates from concurrent balance changes.
 */
@Service
public class AccountService {

    private final AccountRepository accounts;
    private final LedgerEntryRepository ledger;
    private final SimulationFunds funds;
    private final StatementQuery statementQuery;
    private final TemporaryDemoAccounts temporary;

    public AccountService(
            AccountRepository accounts,
            LedgerEntryRepository ledger,
            SimulationFunds funds,
            StatementQuery statementQuery,
            TemporaryDemoAccounts temporary) {
        this.accounts = accounts;
        this.ledger = ledger;
        this.funds = funds;
        this.statementQuery = statementQuery;
        this.temporary = temporary;
    }

    /**
     * The immutable opening balance, excluding transfers and borrowed funds from the credit
     * reference.
     */
    @Transactional(readOnly = true)
    public int openingBalanceCents(UUID accountId) {
        requireExisting(accountId);
        return ledger.findInitialAmount(accountId).orElse(SimulationFunds.MIN_INITIAL_CENTS);
    }

    /**
     * Posts a credit-module ledger entry in the same transaction as the debt; not a public
     * endpoint.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Transaction creditMovement(
            UUID accountId, TransactionType type, int cents, String description) {
        Account account = accounts.requireForUpdate(accountId);
        Transaction movement = account.creditMovement(type, cents, description);
        ledger.saveAndFlush(new LedgerEntry(accountId, null, movement));
        return movement;
    }

    /** Both balance partitions are read from the same account row. */
    @Transactional(readOnly = true)
    public ReserveBalance reserveBalance(UUID accountId) {
        Account account = accounts.require(accountId);
        return new ReserveBalance(account.getBalanceCents(), account.getReserveCents());
    }

    public record ReserveBalance(int availableCents, int reservedCents) {}

    /**
     * Posts an internal reserve transfer while holding the same lock as every other debit and
     * credit.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Transaction reserveMovement(UUID accountId, TransactionType type, int cents) {
        Account account = accounts.requireForUpdate(accountId);
        Transaction movement = account.reserveMovement(type, cents);
        ledger.saveAndFlush(new LedgerEntry(accountId, null, movement));
        return movement;
    }

    /** Opens a fictitious recipient account without login and with a zero balance. */
    @Transactional
    public AccountReference open(String holderName) {
        return reference(accounts.saveAndFlush(new Account(0, holderName)));
    }

    /** Opens a user's account and records its initial balance atomically in the statement. */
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

    /** Checks existence without exposing the entity or repository. */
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
     * Serializes account-related changes, such as enforcing the Pix key limit. The lock must
     * participate in the caller's transaction and remain held until the change completes.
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

    /** Transfers between accounts and returns the debit entry for the source account. */
    @Transactional
    public Transaction transfer(
            UUID fromAccountId, UUID toAccountId, int amountCents, TransferNote note) {
        // Lock both rows in a consistent order. For the same account, the second lookup returns
        // the same object and Account rejects the operation with SELF_TRANSFER.
        boolean fromFirst = fromAccountId.compareTo(toAccountId) <= 0;
        Account first = accounts.requireForUpdate(fromFirst ? fromAccountId : toAccountId);
        Account second = accounts.requireForUpdate(fromFirst ? toAccountId : fromAccountId);
        Account from = fromFirst ? first : second;
        Account to = fromFirst ? second : first;

        temporary.requireCompatible(fromAccountId, toAccountId);
        Account.Transfer transfer = from.transfer(to, amountCents, note);
        // Debit before credit: both entries share the transactionId and are committed in the same
        // transaction.
        ledger.save(new LedgerEntry(fromAccountId, toAccountId, transfer.debit()));
        ledger.saveAndFlush(new LedgerEntry(toAccountId, fromAccountId, transfer.credit()));
        return transfer.debit();
    }

    /**
     * Reads balances and entries from the same database snapshot (REPEATABLE READ), so the latest
     * {@code balanceAfterCents} always matches the balance even during concurrent transfers.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Statement statement(UUID accountId) {
        Account account = accounts.require(accountId);
        return new Statement(
                accountId,
                account.getHolderName(),
                account.getBalanceCents(),
                ledger.findByAccountIdOrderByEntryIdAsc(accountId).stream()
                        .map(LedgerEntry::toTransaction)
                        .toList());
    }

    /** Read the balance and a bounded ledger window from the same database snapshot. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public StatementPage statementPage(
            UUID accountId,
            UUID before,
            java.time.Instant from,
            java.time.Instant until,
            String query,
            int limit) {
        if (limit < 1
                || limit > 100
                || (from != null && until != null && !from.isBefore(until))
                || (query != null && query.length() > 200)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST,
                    "Invalid statement page filters.");
        }
        Account account = accounts.require(accountId);
        var entries = statementQuery.page(accountId, before, from, until, query, limit);
        boolean more = entries.size() > limit;
        var page = new java.util.ArrayList<>(entries.subList(0, Math.min(limit, entries.size())));
        java.util.Collections.reverse(page);
        var transactions = page.stream().map(LedgerEntry::toTransaction).toList();
        UUID next = more ? transactions.getFirst().transactionId() : null;
        return new StatementPage(
                accountId, account.getHolderName(), account.getBalanceCents(), transactions, next);
    }
}
