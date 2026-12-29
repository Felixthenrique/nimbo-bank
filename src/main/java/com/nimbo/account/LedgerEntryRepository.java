package com.nimbo.account;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

interface LedgerEntryRepository extends JpaRepository<LedgerEntry, Long> {

    @org.springframework.data.jpa.repository.Query("select l.amountCents from LedgerEntry l where l.accountId = :accountId and l.type = com.nimbo.account.TransactionType.INITIAL_BALANCE")
    java.util.Optional<Integer> findInitialAmount(@org.springframework.data.repository.query.Param("accountId") UUID accountId);

    /** Extrato em ordem de gravação, que é a mesma ordem em que o saldo mudou. */
    List<LedgerEntry> findByAccountIdOrderByEntryIdAsc(UUID accountId);
}
