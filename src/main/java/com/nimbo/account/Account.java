package com.nimbo.account;

import com.nimbo.account.OperationRejectedException.Reason;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Represents a bank account and enforces its balance invariants: movements must be positive, the
 * balance cannot be negative or exceed {@link Integer#MAX_VALUE} cents, and rejected operations
 * leave it unchanged.
 *
 * <p>This class also maps to the {@code accounts} table. {@link AccountService} ensures mutual
 * exclusion in PostgreSQL by locking the row ({@code SELECT ... FOR UPDATE}) before calling these
 * methods and saving the resulting ledger entries. The {@code synchronized} methods retain thread
 * safety for in-memory use in unit tests without affecting the persisted flow.
 *
 * <p>{@code history} contains only entries created by this instance. For a new in-memory account it
 * is the full statement; for a persisted account the service reads the authoritative statement from
 * {@code ledger_entries}.
 */
@Entity
@Table(name = "accounts")
class Account {

    @Id
    @Column(name = "account_id")
    private UUID accountId;

    // Fictitious account holder name displayed to transfer senders and recipients.
    @Column(name = "holder_name", nullable = false)
    private String holderName;

    // Store balances in cents to avoid rounding errors.
    @Column(name = "balance_cents", nullable = false)
    private int balanceCents;

    @Column(name = "reserve_cents", nullable = false)
    private int reserveCents;

    @Transient private final List<Transaction> history = new ArrayList<>();

    /** The debit and credit sides of a single transfer. */
    record Transfer(Transaction debit, Transaction credit) {}

    protected Account() {
        // Required by JPA.
    }

    public Account(int initialCents) {
        this(initialCents, "Conta de teste");
    }

    public Account(int initialCents, String holderName) {
        if (initialCents < 0) {
            throw new IllegalArgumentException("Initial balance cannot be negative.");
        }
        if (holderName == null || holderName.isBlank()) {
            throw new IllegalArgumentException("Holder name is required.");
        }
        this.accountId = UUID.randomUUID();
        this.balanceCents = initialCents;
        this.holderName = holderName.strip();
    }

    public UUID getAccountId() {
        return accountId;
    }

    public String getHolderName() {
        return holderName;
    }

    public synchronized int getBalanceCents() {
        return balanceCents;
    }

    synchronized int getReserveCents() {
        return reserveCents;
    }

    /** Moves money between the two internal balances; never creates funds. */
    synchronized Transaction reserveMovement(TransactionType type, int cents) {
        requirePositive(cents);
        if (type == TransactionType.RESERVE_SAVE) {
            ensureCanDebit(cents);
            if (cents > Integer.MAX_VALUE - reserveCents) {
                throw new OperationRejectedException(
                        Reason.BALANCE_LIMIT_EXCEEDED, "Reserve balance limit exceeded.");
            }
            reserveCents += cents;
        } else if (type == TransactionType.RESERVE_REDEEM) {
            if (cents > reserveCents) {
                throw new OperationRejectedException(
                        Reason.INSUFFICIENT_RESERVE, "Insufficient reserve balance.");
            }
            ensureCanCredit(cents);
            reserveCents -= cents;
        } else {
            throw new IllegalArgumentException("Unsupported reserve movement.");
        }
        return apply(type, cents, null, TransferNote.NONE, UUID.randomUUID(), now());
    }

    /**
     * Opening entry, created only while the new account is still in the registration transaction.
     */
    synchronized Transaction creditInitialBalance(int amountCents) {
        requirePositive(amountCents);
        if (balanceCents != 0 || !history.isEmpty()) {
            throw new IllegalStateException(
                    "Initial balance can only be credited to a new empty account.");
        }
        ensureCanCredit(amountCents);
        return apply(
                TransactionType.INITIAL_BALANCE,
                amountCents,
                null,
                TransferNote.NONE,
                UUID.randomUUID(),
                now());
    }

    public synchronized Transaction deposit(int amountCents) {
        requirePositive(amountCents);
        ensureCanCredit(amountCents);
        return apply(
                TransactionType.DEPOSIT,
                amountCents,
                null,
                TransferNote.NONE,
                UUID.randomUUID(),
                now());
    }

    public synchronized Transaction withdraw(int amountCents) {
        requirePositive(amountCents);
        ensureCanDebit(amountCents);
        return apply(
                TransactionType.WITHDRAWAL,
                amountCents,
                null,
                TransferNote.NONE,
                UUID.randomUUID(),
                now());
    }

    /**
     * Credit disbursement and repayment operations, never exposed directly through the account API.
     */
    synchronized Transaction creditMovement(TransactionType type, int cents, String description) {
        requirePositive(cents);
        if (type == TransactionType.LOAN_DISBURSEMENT) {
            ensureCanCredit(cents);
        } else if (type == TransactionType.LOAN_REPAYMENT
                || type == TransactionType.CARD_PAYMENT
                || type == TransactionType.CARD_ANTICIPATION) {
            ensureCanDebit(cents);
        } else {
            throw new IllegalArgumentException("Unsupported credit movement.");
        }
        return apply(
                type,
                cents,
                null,
                new TransferNote(null, null, description),
                UUID.randomUUID(),
                now());
    }

    /** Transfers an amount between accounts. The debit and credit must occur together. */
    public Transaction transferTo(Account destination, int amountCents) {
        return transferTo(destination, amountCents, TransferNote.NONE);
    }

    /** Like a regular transfer, but records the Pix key and description on both statements. */
    public Transaction transferTo(Account destination, int amountCents, TransferNote note) {
        return transfer(destination, amountCents, note).debit();
    }

    /** Executes the transfer and returns both entries so the service can persist them. */
    Transfer transfer(Account destination, int amountCents, TransferNote note) {
        if (destination == null) {
            throw new IllegalArgumentException("Destination account is required.");
        }
        if (note == null) {
            throw new IllegalArgumentException("Transfer note is required; use TransferNote.NONE.");
        }
        if (destination == this || destination.accountId.equals(accountId)) {
            throw new OperationRejectedException(
                    Reason.SELF_TRANSFER, "Cannot transfer from an account to itself.");
        }
        requirePositive(amountCents);

        // Acquire locks in the same order to prevent deadlocks between transfers.
        Account first = accountId.compareTo(destination.accountId) < 0 ? this : destination;
        Account second = first == this ? destination : this;

        synchronized (first) {
            synchronized (second) {
                // Validate the source balance and the destination balance limit before proceeding.
                this.ensureCanDebit(amountCents);
                destination.ensureCanCredit(amountCents);

                // After both accounts are validated, record the debit and credit.
                UUID transactionId = UUID.randomUUID();
                Instant now = now();
                Transaction debit =
                        this.apply(
                                TransactionType.TRANSFER_OUT,
                                amountCents,
                                destination,
                                note,
                                transactionId,
                                now);
                Transaction credit =
                        destination.apply(
                                TransactionType.TRANSFER_IN,
                                amountCents,
                                this,
                                note,
                                transactionId,
                                now);
                return new Transfer(debit, credit);
            }
        }
    }

    // Read the balance and entries together to keep the statement consistent.
    public synchronized Statement statement() {
        return new Statement(accountId, holderName, balanceCents, List.copyOf(history));
    }

    // These methods must be called while holding the synchronized lock.

    private static void requirePositive(int amountCents) {
        if (amountCents <= 0) {
            throw new InvalidAmountException("amountCents must be a positive integer.");
        }
    }

    private void ensureCanDebit(int amountCents) {
        if (amountCents > balanceCents) {
            throw new OperationRejectedException(
                    Reason.INSUFFICIENT_FUNDS,
                    "Insufficient funds: balance is "
                            + balanceCents
                            + " cents, requested "
                            + amountCents
                            + ".");
        }
    }

    private void ensureCanCredit(int amountCents) {
        // Check the limit before adding to avoid integer overflow.
        if (amountCents > Integer.MAX_VALUE - balanceCents) {
            throw new OperationRejectedException(
                    Reason.BALANCE_LIMIT_EXCEEDED,
                    "Operation would exceed the maximum balance of "
                            + Integer.MAX_VALUE
                            + " cents.");
        }
    }

    // PostgreSQL stores timestamps with microsecond precision; round here so the operation response
    // and
    // subsequent statement return exactly the same timestamp.
    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    private Transaction apply(
            TransactionType type,
            int amountCents,
            Account counterparty,
            TransferNote note,
            UUID transactionId,
            Instant timestamp) {
        boolean credit =
                type == TransactionType.INITIAL_BALANCE
                        || type == TransactionType.DEPOSIT
                        || type == TransactionType.TRANSFER_IN
                        || type == TransactionType.LOAN_DISBURSEMENT
                        || type == TransactionType.RESERVE_REDEEM;
        balanceCents = credit ? balanceCents + amountCents : balanceCents - amountCents;
        // For Pix, identify the counterparty by holder name and key; its account ID remains
        // internal.
        boolean showAccountId = counterparty != null && note.pixKey() == null;
        Transaction entry =
                new Transaction(
                        transactionId,
                        type,
                        amountCents,
                        balanceCents,
                        showAccountId ? counterparty.accountId : null,
                        timestamp,
                        counterparty == null ? null : counterparty.holderName,
                        note.pixKeyType(),
                        note.pixKey(),
                        note.description());
        history.add(entry);
        return entry;
    }
}
