package com.nimbo.pix;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface PixKeyRepository extends JpaRepository<StoredPixKey, UUID> {

    Optional<StoredPixKey> findByValue(String value);

    List<StoredPixKey> findByAccountIdOrderByCreatedAtAscValueAsc(UUID accountId);

    long countByAccountId(UUID accountId);

    /**
     * Grava a chave se o valor estiver livre e devolve 1; se outro cadastro já usa o valor, devolve 0.
     * Com {@code ON CONFLICT DO NOTHING} o conflito não vira erro de SQL, então a transação continua
     * válida (não fica marcada para rollback). Se houver um cadastro concorrente ainda não confirmado,
     * o PostgreSQL espera o commit dele antes de decidir.
     */
    @Modifying
    @Query(value = """
            insert into pix_keys (key_id, account_id, type, key_value, created_at)
            values (:keyId, :accountId, :type, :value, :createdAt)
            on conflict (key_value) do nothing""", nativeQuery = true)
    int insertIfValueIsFree(@Param("keyId") UUID keyId, @Param("accountId") UUID accountId,
                            @Param("type") String type, @Param("value") String value,
                            @Param("createdAt") Instant createdAt);

    @Modifying
    @Query("delete from StoredPixKey k where k.keyId = :keyId and k.accountId = :accountId")
    int deleteOwnKey(@Param("accountId") UUID accountId, @Param("keyId") UUID keyId);
}
