package com.nimbo.security;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

interface WebAuthnCredentialRepository extends JpaRepository<WebAuthnCredential, String> {

    List<WebAuthnCredential> findByAccountIdOrderByCreatedAtAscCredentialIdAsc(UUID accountId);

    boolean existsByAccountId(UUID accountId);

    /**
     * Inserts the credential and returns 1, or returns 0 if the ID already exists. A credential ID
     * never changes ownership.
     */
    @Transactional
    @Modifying
    @Query(
            value =
                    """
insert into webauthn_credentials (credential_id, account_id, public_key_cose, signature_count, created_at)
values (:credentialId, :accountId, :publicKeyCose, :signatureCount, :createdAt)
on conflict (credential_id) do nothing""",
            nativeQuery = true)
    int insertIfAbsent(
            @Param("credentialId") String credentialId,
            @Param("accountId") UUID accountId,
            @Param("publicKeyCose") byte[] publicKeyCose,
            @Param("signatureCount") long signatureCount,
            @Param("createdAt") Instant createdAt);

    @Transactional
    @Modifying
    @Query(
            "update WebAuthnCredential c set c.signatureCount = :signatureCount where"
                + " c.credentialId = :credentialId")
    int updateSignatureCount(
            @Param("credentialId") String credentialId,
            @Param("signatureCount") long signatureCount);

    @Transactional
    @Modifying
    @Query(
            "delete from WebAuthnCredential c where c.credentialId = :credentialId and c.accountId"
                + " = :accountId")
    int deleteOwnCredential(
            @Param("accountId") UUID accountId, @Param("credentialId") String credentialId);
}
