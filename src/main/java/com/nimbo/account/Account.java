package com.nimbo.account;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.nimbo.account.OperationRejectedException.Reason;

/**
 * Representa uma conta bancária e seu histórico de transações.
 *
 * <p>O synchronized evita que operações simultâneas alterem o saldo da mesma conta.
 * Se uma operação for recusada, o saldo e o extrato permanecem iguais.
 */
public class Account {
    private final UUID accountId = UUID.randomUUID();
    private final List<Transaction> history = new ArrayList<>();
    // Guardamos o saldo em centavos para evitar erros de arredondamento.
    private int balanceCents;

    public Account(int initialCents) {
        if (initialCents < 0) {
            throw new IllegalArgumentException("Initial balance cannot be negative.");
        }
        this.balanceCents = initialCents;
    }

    public UUID getAccountId() {
        return accountId;
    }

    public synchronized int getBalanceCents() {
        return balanceCents;
    }

    public synchronized Transaction deposit(int amountCents) {
        requirePositive(amountCents);
        ensureCanCredit(amountCents);
        return apply(TransactionType.DEPOSIT, amountCents, null, UUID.randomUUID(), Instant.now());
    }

    public synchronized Transaction withdraw(int amountCents) {
        requirePositive(amountCents);
        ensureCanDebit(amountCents);
        return apply(TransactionType.WITHDRAWAL, amountCents, null, UUID.randomUUID(), Instant.now());
    }

    /** Transfere o valor entre as contas. O débito e o crédito precisam ocorrer juntos. */
    public Transaction transferTo(Account destination, int amountCents) {
        if (destination == null) {
            throw new IllegalArgumentException("Destination account is required.");
        }
        if (destination == this) {
            throw new OperationRejectedException(Reason.SELF_TRANSFER,
                    "Cannot transfer from an account to itself.");
        }
        requirePositive(amountCents);

        // Adquirimos os locks na mesma ordem para evitar deadlocks entre transferências.
        Account first = accountId.compareTo(destination.accountId) < 0 ? this : destination;
        Account second = first == this ? destination : this;

        synchronized (first) {
            synchronized (second) {
                // Valida o saldo da origem e o limite do destino antes de transferir.
                this.ensureCanDebit(amountCents);
                destination.ensureCanCredit(amountCents);

                // Após validar as duas contas, registra o débito e o crédito.
                UUID transactionId = UUID.randomUUID();
                Instant now = Instant.now();
                Transaction debit = this.apply(TransactionType.TRANSFER_OUT, amountCents,
                        destination.accountId, transactionId, now);
                destination.apply(TransactionType.TRANSFER_IN, amountCents, this.accountId, transactionId, now);
                return debit;
            }
        }
    }

    // Consulta o saldo e os lançamentos juntos para manter o extrato consistente.
    public synchronized Statement statement() {
        return new Statement(accountId, balanceCents, List.copyOf(history));
    }

    // Estes métodos devem ser chamados dentro de um bloco synchronized.

    private static void requirePositive(int amountCents) {
        if (amountCents <= 0) {
            throw new InvalidAmountException("amountCents must be a positive integer.");
        }
    }

    private void ensureCanDebit(int amountCents) {
        if (amountCents > balanceCents) {
            throw new OperationRejectedException(Reason.INSUFFICIENT_FUNDS,
                    "Insufficient funds: balance is " + balanceCents + " cents, requested " + amountCents + ".");
        }
    }

    private void ensureCanCredit(int amountCents) {
        // Verifica o limite antes de somar, evitando overflow.
        if (amountCents > Integer.MAX_VALUE - balanceCents) {
            throw new OperationRejectedException(Reason.BALANCE_LIMIT_EXCEEDED,
                    "Operation would exceed the maximum balance of " + Integer.MAX_VALUE + " cents.");
        }
    }

    private Transaction apply(TransactionType type, int amountCents, UUID counterparty,
                              UUID transactionId, Instant timestamp) {
        boolean credit = type == TransactionType.DEPOSIT || type == TransactionType.TRANSFER_IN;
        balanceCents = credit ? balanceCents + amountCents : balanceCents - amountCents;
        Transaction entry = new Transaction(transactionId, type, amountCents, balanceCents, counterparty, timestamp);
        history.add(entry);
        return entry;
    }
}
