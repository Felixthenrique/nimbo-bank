package com.nimbo.account;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

interface LedgerEntryRepository extends JpaRepository<LedgerEntry, Long> {

    @org.springframework.data.jpa.repository.Query(
            "select l.amountCents from LedgerEntry l where l.accountId = :accountId and l.type ="
                + " com.nimbo.account.TransactionType.INITIAL_BALANCE")
    java.util.Optional<Integer> findInitialAmount(
            @org.springframework.data.repository.query.Param("accountId") UUID accountId);

    /** Returns the statement in insertion order, which matches the order of balance changes. */
    List<LedgerEntry> findByAccountIdOrderByEntryIdAsc(UUID accountId);
}
