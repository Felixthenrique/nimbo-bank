package com.nimbo.account;

import java.time.Instant;
import java.util.UUID;

/**
 * Cada lançamento registra uma operação que já ocorreu e não pode ser alterada.
 *
 * <p>{@code amountCents} é sempre positivo; o {@code type} diz se o dinheiro entrou ou saiu.
 * Os dois lados de uma transferência compartilham o mesmo {@code transactionId}, e
 * {@code balanceAfterCents} registra o saldo após cada operação, facilitando a conferência do extrato.
 * {@code counterpartyAccountId} só é preenchido em transferências.
 */
public record Transaction(
        UUID transactionId,
        TransactionType type,
        int amountCents,
        int balanceAfterCents,
        UUID counterpartyAccountId,
        Instant timestamp) {
}
