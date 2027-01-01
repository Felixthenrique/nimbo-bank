package com.nimbo.auth;

import com.nimbo.account.AccountReference;
import com.nimbo.account.AccountService;
import com.nimbo.auth.LoginException.Code;
import com.nimbo.demo.PublicDemoQuota;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;

/**
 * Registration creates the account, opening entry, and owning sign-in in one transaction. If the
 * email already exists, including during concurrent duplicate registrations, nothing is committed.
 */
@Service
public class RegistrationService {

    private final AccountService accounts;
    private final UserLoginRepository logins;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;
    private final TransactionTemplate transaction;
    private final PublicDemoQuota publicQuota;

    public RegistrationService(
            AccountService accounts,
            UserLoginRepository logins,
            PasswordEncoder passwordEncoder,
            Clock clock,
            PlatformTransactionManager transactionManager,
            PublicDemoQuota publicQuota) {
        this.accounts = accounts;
        this.logins = logins;
        this.passwordEncoder = passwordEncoder;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
        this.publicQuota = publicQuota;
    }

    public record NewUser(
            String email, String holderName, String password, String passwordConfirmation) {
        @Override
        public String toString() {
            return "NewUser[email=" + email + ", password=***]";
        }
    }

    /**
     * Validates input, computes the expensive BCrypt hash outside the transaction, and persists
     * account and sign-in together.
     */
    public UserLogin register(NewUser user) {
        String email = Credentials.requireValidEmail(user.email());
        String name = Credentials.requireValidName(user.holderName());
        Credentials.requireValidPassword(user.password(), user.passwordConfirmation(), email);
        String hash = passwordEncoder.encode(user.password());
        try {
            return transaction.execute(
                    status -> {
                        if (logins.existsByEmail(email)) {
                            throw taken();
                        }
                        publicQuota.registration();
                        AccountReference account = accounts.openRegistered(name);
                        // saveAndFlush ensures the database's unique-email constraint is checked
                        // inside this transaction.
                        return logins.saveAndFlush(
                                new UserLogin(account.accountId(), email, hash, clock.instant()));
                    });
        } catch (DataIntegrityViolationException race) {
            // Another registration for this email won the race; the entire transaction, including
            // account creation, was rolled back.
            throw taken();
        }
    }

    private static LoginException taken() {
        return new LoginException(
                Code.REGISTRATION_REJECTED,
                "This e-mail cannot be used. Choose another internal @nimbo.com address.");
    }
}
