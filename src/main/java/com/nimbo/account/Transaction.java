package com.nimbo.account;

import com.nimbo.pix.PixKeyType;

import java.time.Instant;
import java.util.UUID;

/**
 * Each entry records an operation that has already taken place and cannot be changed.
 *
 * <p>{@code amountCents} is always positive; {@code type} indicates whether funds entered or left
 * the account. Both sides of a transfer share the same {@code transactionId}, and {@code
 * balanceAfterCents} records the post-operation balance to support statement reconciliation.
 *
 * <p>Counterparty and Pix details describe transfers; the name is fictitious and the Pix key
 * appears on both sides. {@code counterpartyAccountId} is null for key-based transfers to keep that
 * account ID private. Descriptions may also identify credit-module entries.
 */
public record Transaction(
        UUID transactionId,
        TransactionType type,
        int amountCents,
        int balanceAfterCents,
        UUID counterpartyAccountId,
        Instant timestamp,
        String counterpartyName,
        PixKeyType pixKeyType,
        String pixKey,
        String description) {

    /** Entry without transfer details, such as a test credit or withdrawal. */
    public Transaction(
            UUID transactionId,
            TransactionType type,
            int amountCents,
            int balanceAfterCents,
            UUID counterpartyAccountId,
            Instant timestamp) {
        this(
                transactionId,
                type,
                amountCents,
                balanceAfterCents,
                counterpartyAccountId,
                timestamp,
                null,
                null,
                null,
                null);
    }
}
