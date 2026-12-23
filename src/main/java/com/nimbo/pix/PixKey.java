package com.nimbo.pix;

import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnore;

/** Chave Pix cadastrada. A conta dona da chave fica só no servidor e não aparece no JSON. */
public record PixKey(UUID keyId, PixKeyType type, String value, Instant createdAt, @JsonIgnore UUID accountId) {
}
