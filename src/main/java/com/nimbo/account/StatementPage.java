package com.nimbo.account;

import java.util.List;
import java.util.UUID;

/** A bounded window of the ledger, ordered oldest to newest within the page. */
public record StatementPage(
        UUID accountId,
        String holderName,
        int balanceCents,
        List<Transaction> transactions,
        UUID nextCursor) {}
