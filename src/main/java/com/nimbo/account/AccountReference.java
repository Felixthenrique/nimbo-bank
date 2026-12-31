package com.nimbo.account;

import java.util.UUID;

/** Identification data that can cross the module boundary without exposing the persisted entity. */
public record AccountReference(UUID accountId, String holderName) {
}
