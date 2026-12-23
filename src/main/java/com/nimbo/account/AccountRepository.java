package com.nimbo.account;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Repository;

@Repository
public class AccountRepository {
    private final Map<UUID, Account> accounts = new ConcurrentHashMap<>();

    public void save(Account account) {
        accounts.put(account.getAccountId(), account);
    }

    public Account findById(UUID accountID) {
        return accounts.get(accountID);
    }

    /** Busca a conta ou lança {@link AccountNotFoundException} (HTTP 404). */
    public Account require(UUID accountId) {
        Account account = accounts.get(accountId);
        if (account == null) {
            throw new AccountNotFoundException(accountId);
        }
        return account;
    }
}
