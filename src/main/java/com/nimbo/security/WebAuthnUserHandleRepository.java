package com.nimbo.security;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import jakarta.persistence.LockModeType;

interface WebAuthnUserHandleRepository extends JpaRepository<WebAuthnUserHandle, UUID> {

    Optional<WebAuthnUserHandle> findByUserHandle(byte[] userHandle);

    /** Serve de trava por conta durante a conferência de uma assinatura e a gravação do contador. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select h from WebAuthnUserHandle h where h.accountId = :accountId")
    Optional<WebAuthnUserHandle> findForUpdate(@Param("accountId") UUID accountId);

    /** Cria o handle se a conta ainda não tiver um; em pedidos simultâneos, o primeiro vale. */
    @Transactional
    @Modifying
    @Query(value = """
            insert into webauthn_user_handles (account_id, user_handle)
            values (:accountId, :userHandle)
            on conflict (account_id) do nothing""", nativeQuery = true)
    int insertIfAbsent(@Param("accountId") UUID accountId, @Param("userHandle") byte[] userHandle);
}
