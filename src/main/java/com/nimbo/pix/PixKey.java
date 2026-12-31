package com.nimbo.pix;

import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnore;

/** Registered Pix key. The owning account remains server-side and is not included in JSON. */
public record PixKey(UUID keyId, PixKeyType type, String value, Instant createdAt, @JsonIgnore UUID accountId) {
}
