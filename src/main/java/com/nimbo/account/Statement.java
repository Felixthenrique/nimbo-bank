package com.nimbo.account;

import java.util.List;
import java.util.UUID;

/** Titular fictício, saldo atual e lançamentos da conta em ordem cronológica. */
public record Statement(UUID accountId, String holderName, int balanceCents, List<Transaction> transactions) {
}
