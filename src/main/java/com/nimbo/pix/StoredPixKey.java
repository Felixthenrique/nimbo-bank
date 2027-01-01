package com.nimbo.pix;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/** Maps a {@code pix_keys} row. Outside this package the key is exposed as {@link PixKey}. */
@Entity
@Table(name = "pix_keys")
class StoredPixKey {

    @Id
    @Column(name = "key_id")
    private UUID keyId;

    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, updatable = false)
    private PixKeyType type;

    @Column(name = "key_value", nullable = false, updatable = false)
    private String value;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected StoredPixKey() {
        // Required by JPA.
    }

    PixKey toPixKey() {
        return new PixKey(keyId, type, value, createdAt, accountId);
    }
}
