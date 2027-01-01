package com.nimbo.security;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

interface WebAuthnUserHandleRepository extends JpaRepository<WebAuthnUserHandle, UUID> {

    Optional<WebAuthnUserHandle> findByUserHandle(byte[] userHandle);

    /** Provides a per-account lock while verifying signatures and updating counters. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select h from WebAuthnUserHandle h where h.accountId = :accountId")
    Optional<WebAuthnUserHandle> findForUpdate(@Param("accountId") UUID accountId);

    /** Creates the handle if the account does not have one; the first concurrent request wins. */
    @Transactional
    @Modifying
    @Query(
            value =
                    """
                    insert into webauthn_user_handles (account_id, user_handle)
                    values (:accountId, :userHandle)
                    on conflict (account_id) do nothing""",
            nativeQuery = true)
    int insertIfAbsent(@Param("accountId") UUID accountId, @Param("userHandle") byte[] userHandle);
}
