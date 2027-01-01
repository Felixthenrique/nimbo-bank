package com.nimbo.account;

import com.nimbo.pix.PixKeyType;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * Maps a row in {@code ledger_entries}: a {@link Transaction} persisted for an account.
 *
 * <p>Counterparty details (name, Pix key, and description) are copied at execution time. The
 * counterparty account ID is retained for all transfers but is included in the API only for
 * transfers without a Pix key, as before.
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
        // Required by JPA.
    }

    /** Entry for {@code accountId}; {@code counterpartyAccountId} is null outside transfers. */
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
        return new Transaction(
                transactionId,
                type,
                amountCents,
                balanceAfterCents,
                visibleCounterparty,
                occurredAt,
                counterpartyName,
                pixKeyType,
                pixKey,
                description);
    }
}
