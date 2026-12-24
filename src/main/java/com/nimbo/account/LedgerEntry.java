package com.nimbo.account;

import java.time.Instant;
import java.util.UUID;

import com.nimbo.pix.PixKeyType;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Linha da tabela {@code ledger_entries}: um {@link Transaction} gravado para uma conta.
 *
 * <p>Os dados da outra parte (nome, chave Pix e descrição) são copiados no momento da operação.
 * O ID da conta da outra parte é guardado sempre nas transferências, mas só aparece na API quando
 * não houve chave Pix, como antes.
 */
@Entity
@Table(name = "ledger_entries")
class LedgerEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "entry_id")
    private Long entryId;

    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    @Column(name = "transaction_id", nullable = false, updatable = false)
    private UUID transactionId;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, updatable = false)
    private TransactionType type;

    @Column(name = "amount_cents", nullable = false, updatable = false)
    private int amountCents;

    @Column(name = "balance_after_cents", nullable = false, updatable = false)
    private int balanceAfterCents;

    @Column(name = "counterparty_account_id", updatable = false)
    private UUID counterpartyAccountId;

    @Column(name = "counterparty_name", updatable = false)
    private String counterpartyName;

    @Enumerated(EnumType.STRING)
    @Column(name = "pix_key_type", updatable = false)
    private PixKeyType pixKeyType;

    @Column(name = "pix_key", updatable = false)
    private String pixKey;

    @Column(name = "description", updatable = false)
    private String description;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    protected LedgerEntry() {
        // Exigido pelo JPA.
    }

    /** Lançamento da conta {@code accountId}; {@code counterpartyAccountId} é nulo fora das transferências. */
    LedgerEntry(UUID accountId, UUID counterpartyAccountId, Transaction entry) {
        this.accountId = accountId;
        this.counterpartyAccountId = counterpartyAccountId;
        this.transactionId = entry.transactionId();
        this.type = entry.type();
        this.amountCents = entry.amountCents();
        this.balanceAfterCents = entry.balanceAfterCents();
        this.counterpartyName = entry.counterpartyName();
        this.pixKeyType = entry.pixKeyType();
        this.pixKey = entry.pixKey();
        this.description = entry.description();
        this.occurredAt = entry.timestamp();
    }

    Transaction toTransaction() {
        UUID visibleCounterparty = pixKey == null ? counterpartyAccountId : null;
        return new Transaction(transactionId, type, amountCents, balanceAfterCents, visibleCounterparty, occurredAt,
                counterpartyName, pixKeyType, pixKey, description);
    }
}
