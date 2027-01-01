package com.nimbo.account;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

interface AccountRepository extends JpaRepository<Account, UUID> {

    /**
     * Loads the account with {@code SELECT ... FOR UPDATE}: competing transactions wait for the
     * commit before acquiring the same row lock. Must be used within a transaction.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Account a where a.accountId = :accountId")
    Optional<Account> findForUpdate(@Param("accountId") UUID accountId);

    /** Finds the account or throws {@link AccountNotFoundException} (HTTP 404). */
    default Account require(UUID accountId) {
        return findById(accountId).orElseThrow(() -> new AccountNotFoundException(accountId));
    }

    /** Locks the account or throws {@link AccountNotFoundException} (HTTP 404). */
    default Account requireForUpdate(UUID accountId) {
        return findForUpdate(accountId).orElseThrow(() -> new AccountNotFoundException(accountId));
    }
}
