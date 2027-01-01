package com.nimbo.auth;

import com.nimbo.account.AccountService;
import com.nimbo.account.FictitiousNames;
import com.nimbo.demo.PublicDemoQuota;
import com.nimbo.demo.TemporaryDemoAccounts;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/** A one-click demo owns a fresh account, not a shared user or stored password. */
@Service
class GuestAccountService {
    private static final Duration TTL = Duration.ofMinutes(30);
    private final AccountService accounts;
    private final PublicDemoQuota quota;
    private final TemporaryDemoAccounts temporary;
    private final Clock clock;

    GuestAccountService(
            AccountService accounts,
            PublicDemoQuota quota,
            TemporaryDemoAccounts temporary,
            Clock clock) {
        this.accounts = accounts;
        this.quota = quota;
        this.temporary = temporary;
        this.clock = clock;
    }

    @Transactional
    public NimboUser create() {
        // Shares the persistent capacity limit with standard registration.
        quota.registration();
        var account = accounts.openRegistered(FictitiousNames.next());
        Instant expiresAt = clock.instant().plus(TTL);
        temporary.mark(account.accountId(), account.accountId(), expiresAt);
        return NimboUser.guest(account.accountId(), expiresAt);
    }
}
