package com.nimbo.account;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.nimbo.account.OperationRejectedException.Reason;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

/**
 * Representa uma conta bancária e as regras de saldo: valores positivos, saldo nunca negativo e
 * nunca acima de {@link Integer#MAX_VALUE} centavos. Se uma operação for recusada, nada muda.
 *
 * <p>A mesma classe é a linha da tabela {@code accounts}. No banco, quem garante a exclusão mútua é
 * o {@link AccountService}: ele trava a linha ({@code SELECT ... FOR UPDATE}) antes de chamar estes
 * métodos e grava os lançamentos que eles devolvem. O {@code synchronized} continua valendo para o
 * uso em memória (testes de unidade), sem custo no fluxo persistido.
 *
 * <p>{@code history} guarda só os lançamentos feitos por este objeto. Numa conta nova, em memória, é
 * o extrato completo; numa conta carregada do banco, o extrato verdadeiro é a tabela
 * {@code ledger_entries}, lida pelo serviço.
 */
@Entity
@Table(name = "accounts")
class Account {

    @Id
    @Column(name = "account_id")
    private UUID accountId;

    // Nome fictício exibido para quem envia ou recebe uma transferência.
    @Column(name = "holder_name", nullable = false)
    private String holderName;

    // Guardamos o saldo em centavos para evitar erros de arredondamento.
    @Column(name = "balance_cents", nullable = false)
    private int balanceCents;

    @Transient
    private final List<Transaction> history = new ArrayList<>();

    /** Lado de saída e lado de entrada de uma mesma transferência. */
    record Transfer(Transaction debit, Transaction credit) {
    }

    protected Account() {
        // Exigido pelo JPA.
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

    /** Lançamento de abertura, chamado apenas enquanto a conta nova ainda está na transação de cadastro. */
    synchronized Transaction creditInitialBalance(int amountCents) {
        requirePositive(amountCents);
        if (balanceCents != 0 || !history.isEmpty()) {
            throw new IllegalStateException("Initial balance can only be credited to a new empty account.");
        }
        ensureCanCredit(amountCents);
        return apply(TransactionType.INITIAL_BALANCE, amountCents, null, TransferNote.NONE, UUID.randomUUID(), now());
    }

    public synchronized Transaction deposit(int amountCents) {
        requirePositive(amountCents);
        ensureCanCredit(amountCents);
        return apply(TransactionType.DEPOSIT, amountCents, null, TransferNote.NONE, UUID.randomUUID(), now());
    }

    public synchronized Transaction withdraw(int amountCents) {
        requirePositive(amountCents);
        ensureCanDebit(amountCents);
        return apply(TransactionType.WITHDRAWAL, amountCents, null, TransferNote.NONE, UUID.randomUUID(), now());
    }

    /** Crédito e cobrança do módulo financeiro; nunca expostos diretamente pela API da conta. */
    synchronized Transaction creditMovement(TransactionType type, int cents, String description) {
        requirePositive(cents);
        if (type == TransactionType.LOAN_DISBURSEMENT) {
            ensureCanCredit(cents);
        } else if (type == TransactionType.LOAN_REPAYMENT || type == TransactionType.CARD_PAYMENT) {
            ensureCanDebit(cents);
        } else {
            throw new IllegalArgumentException("Unsupported credit movement.");
        }
        return apply(type, cents, null, new TransferNote(null, null, description), UUID.randomUUID(), now());
    }

    /** Transfere o valor entre as contas. O débito e o crédito precisam ocorrer juntos. */
    public Transaction transferTo(Account destination, int amountCents) {
        return transferTo(destination, amountCents, TransferNote.NONE);
    }

    /** Igual à transferência simples, registrando a chave Pix e a descrição nos dois extratos. */
    public Transaction transferTo(Account destination, int amountCents, TransferNote note) {
        return transfer(destination, amountCents, note).debit();
    }

    /** Executa a transferência e devolve os dois lançamentos, para o serviço gravar ambos. */
    Transfer transfer(Account destination, int amountCents, TransferNote note) {
        if (destination == null) {
            throw new IllegalArgumentException("Destination account is required.");
        }
        if (note == null) {
            throw new IllegalArgumentException("Transfer note is required; use TransferNote.NONE.");
        }
        if (destination == this || destination.accountId.equals(accountId)) {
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
                Instant now = now();
                Transaction debit = this.apply(TransactionType.TRANSFER_OUT, amountCents,
                        destination, note, transactionId, now);
                Transaction credit = destination.apply(TransactionType.TRANSFER_IN, amountCents, this, note,
                        transactionId, now);
                return new Transfer(debit, credit);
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

    // O PostgreSQL guarda microssegundos; arredondamos aqui para a resposta da operação e o extrato
    // lido depois mostrarem exatamente o mesmo horário.
    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    private Transaction apply(TransactionType type, int amountCents, Account counterparty, TransferNote note,
                              UUID transactionId, Instant timestamp) {
        boolean credit = type == TransactionType.INITIAL_BALANCE || type == TransactionType.DEPOSIT
                || type == TransactionType.TRANSFER_IN || type == TransactionType.LOAN_DISBURSEMENT;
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
