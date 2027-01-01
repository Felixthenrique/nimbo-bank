package com.nimbo.security;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

interface PinCredentialRepository extends JpaRepository<PinCredential, UUID> {

    /** Locks the account PIN so concurrent attempts are verified and counted one at a time. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PinCredential p where p.accountId = :accountId")
    Optional<PinCredential> findForUpdate(@Param("accountId") UUID accountId);

    /** Initial registration returns 0 without a SQL error if the account already has a PIN. */
    @Modifying
    @Query(
            value =
                    """
insert into pin_credentials (account_id, salt, iterations, pin_hash, failed_attempts)
values (:accountId, :salt, :iterations, :hash, 0)
on conflict (account_id) do nothing""",
            nativeQuery = true)
    int insertIfAbsent(
            @Param("accountId") UUID accountId,
            @Param("salt") byte[] salt,
            @Param("iterations") int iterations,
            @Param("hash") byte[] hash);
}
