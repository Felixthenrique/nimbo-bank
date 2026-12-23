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
    // Nome fictício exibido para quem envia ou recebe uma transferência.
    private final String holderName;
    private final List<Transaction> history = new ArrayList<>();
    // Guardamos o saldo em centavos para evitar erros de arredondamento.
    private int balanceCents;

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

    public synchronized Transaction deposit(int amountCents) {
        requirePositive(amountCents);
        ensureCanCredit(amountCents);
        return apply(TransactionType.DEPOSIT, amountCents, null, TransferNote.NONE, UUID.randomUUID(), Instant.now());
    }

    public synchronized Transaction withdraw(int amountCents) {
        requirePositive(amountCents);
        ensureCanDebit(amountCents);
        return apply(TransactionType.WITHDRAWAL, amountCents, null, TransferNote.NONE, UUID.randomUUID(), Instant.now());
    }

    /** Transfere o valor entre as contas. O débito e o crédito precisam ocorrer juntos. */
    public Transaction transferTo(Account destination, int amountCents) {
        return transferTo(destination, amountCents, TransferNote.NONE);
    }

    /** Igual à transferência simples, registrando a chave Pix e a descrição nos dois extratos. */
    public Transaction transferTo(Account destination, int amountCents, TransferNote note) {
        if (destination == null) {
            throw new IllegalArgumentException("Destination account is required.");
        }
        if (note == null) {
            throw new IllegalArgumentException("Transfer note is required; use TransferNote.NONE.");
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
                        destination, note, transactionId, now);
                destination.apply(TransactionType.TRANSFER_IN, amountCents, this, note, transactionId, now);
                return debit;
            }
        }
    }

    // Consulta o saldo e os lançamentos juntos para manter o extrato consistente.
    public synchronized Statement statement() {
        return new Statement(accountId, holderName, balanceCents, List.copyOf(history));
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

    private Transaction apply(TransactionType type, int amountCents, Account counterparty, TransferNote note,
                              UUID transactionId, Instant timestamp) {
        boolean credit = type == TransactionType.DEPOSIT || type == TransactionType.TRANSFER_IN;
        balanceCents = credit ? balanceCents + amountCents : balanceCents - amountCents;
        // No Pix, a outra parte é identificada pelo nome e pela chave; o ID da conta continua interno.
        boolean showAccountId = counterparty != null && note.pixKey() == null;
        Transaction entry = new Transaction(transactionId, type, amountCents, balanceCents,
                showAccountId ? counterparty.accountId : null, timestamp,
                counterparty == null ? null : counterparty.holderName,
                note.pixKeyType(), note.pixKey(), note.description());
        history.add(entry);
        return entry;
    }
}
