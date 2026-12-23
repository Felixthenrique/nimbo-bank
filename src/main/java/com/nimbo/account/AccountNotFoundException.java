package com.nimbo.account;

import java.util.UUID;

/** Conta não encontrada (HTTP 404). */
public class AccountNotFoundException extends RuntimeException {
    public AccountNotFoundException(UUID accountId) {
        super("Account " + accountId + " was not found.");
    }
}
