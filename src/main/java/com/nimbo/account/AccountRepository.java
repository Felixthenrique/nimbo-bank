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
}


