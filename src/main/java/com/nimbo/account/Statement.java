package com.nimbo.account;

import java.util.List;
import java.util.UUID;

/** Saldo atual e lançamentos da conta em ordem cronológica. */
public record Statement(UUID accountId, int balanceCents, List<Transaction> transactions) {
}
