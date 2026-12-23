package com.nimbo.account;

import java.time.Instant;
import java.util.UUID;

import com.nimbo.pix.PixKeyType;

/**
 * Cada lançamento registra uma operação que já ocorreu e não pode ser alterada.
 *
 * <p>{@code amountCents} é sempre positivo; o {@code type} diz se o dinheiro entrou ou saiu.
 * Os dois lados de uma transferência compartilham o mesmo {@code transactionId}, e
 * {@code balanceAfterCents} registra o saldo após cada operação, facilitando a conferência do extrato.
 *
 * <p>Os campos {@code counterparty*}, {@code pixKey*} e {@code description} só são preenchidos em
 * transferências. O nome é fictício; a chave é a usada para enviar o Pix e aparece nos dois lados.
 * Em transferências por chave, {@code counterpartyAccountId} fica nulo para não expor o ID da conta.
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

    /** Lançamento sem dados de transferência (crédito de teste e saque). */
    public Transaction(UUID transactionId, TransactionType type, int amountCents, int balanceAfterCents,
                       UUID counterpartyAccountId, Instant timestamp) {
        this(transactionId, type, amountCents, balanceAfterCents, counterpartyAccountId, timestamp,
                null, null, null, null);
    }
}
