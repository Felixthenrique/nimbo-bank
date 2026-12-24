package com.nimbo.account;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

interface LedgerEntryRepository extends JpaRepository<LedgerEntry, Long> {

    /** Extrato em ordem de gravação, que é a mesma ordem em que o saldo mudou. */
    List<LedgerEntry> findByAccountIdOrderByEntryIdAsc(UUID accountId);
}
