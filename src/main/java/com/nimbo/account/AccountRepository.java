package com.nimbo.account;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

public interface AccountRepository extends JpaRepository<Account, UUID> {

    /**
     * Carrega a conta com {@code SELECT ... FOR UPDATE}: outras transações que queiram travar a mesma
     * linha esperam o commit. Só faz sentido dentro de uma transação.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Account a where a.accountId = :accountId")
    Optional<Account> findForUpdate(@Param("accountId") UUID accountId);

    /** Busca a conta ou lança {@link AccountNotFoundException} (HTTP 404). */
    default Account require(UUID accountId) {
        return findById(accountId).orElseThrow(() -> new AccountNotFoundException(accountId));
    }

    /** Trava a conta ou lança {@link AccountNotFoundException} (HTTP 404). */
    default Account requireForUpdate(UUID accountId) {
        return findForUpdate(accountId).orElseThrow(() -> new AccountNotFoundException(accountId));
    }
}
