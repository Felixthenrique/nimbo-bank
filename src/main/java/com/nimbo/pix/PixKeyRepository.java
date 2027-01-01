package com.nimbo.pix;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

interface PixKeyRepository extends JpaRepository<StoredPixKey, UUID> {

    Optional<StoredPixKey> findByValue(String value);

    List<StoredPixKey> findByAccountIdOrderByCreatedAtAscValueAsc(UUID accountId);

    long countByAccountId(UUID accountId);

    /**
     * Inserts the key and returns 1 if its value is available, or 0 if already registered. {@code
     * ON CONFLICT DO NOTHING} prevents a SQL error from invalidating the transaction or marking it
     * for rollback. If a concurrent registration is awaiting commit, PostgreSQL waits before
     * deciding.
     */
    @Modifying
    @Query(
            value =
                    """
                    insert into pix_keys (key_id, account_id, type, key_value, created_at)
                    values (:keyId, :accountId, :type, :value, :createdAt)
                    on conflict (key_value) do nothing""",
            nativeQuery = true)
    int insertIfValueIsFree(
            @Param("keyId") UUID keyId,
            @Param("accountId") UUID accountId,
            @Param("type") String type,
            @Param("value") String value,
            @Param("createdAt") Instant createdAt);

    @Modifying
    @Query("delete from StoredPixKey k where k.keyId = :keyId and k.accountId = :accountId")
    int deleteOwnKey(@Param("accountId") UUID accountId, @Param("keyId") UUID keyId);
}
