package com.nimbo.security;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

interface PinCredentialRepository extends JpaRepository<PinCredential, UUID> {

    /** Trava o PIN da conta: tentativas simultâneas são conferidas e contadas uma de cada vez. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PinCredential p where p.accountId = :accountId")
    Optional<PinCredential> findForUpdate(@Param("accountId") UUID accountId);

    /** Cadastro inicial: devolve 0, sem erro de SQL, se a conta já tiver PIN. */
    @Modifying
    @Query(value = """
            insert into pin_credentials (account_id, salt, iterations, pin_hash, failed_attempts)
            values (:accountId, :salt, :iterations, :hash, 0)
            on conflict (account_id) do nothing""", nativeQuery = true)
    int insertIfAbsent(@Param("accountId") UUID accountId, @Param("salt") byte[] salt,
                       @Param("iterations") int iterations, @Param("hash") byte[] hash);
}
