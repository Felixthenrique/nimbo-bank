package com.nimbo.account;

import java.util.List;
import java.util.UUID;

/** Fictitious holder, current balance, and account entries in chronological order. */
public record Statement(
        UUID accountId, String holderName, int balanceCents, List<Transaction> transactions) {}
