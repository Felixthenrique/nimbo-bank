package com.nimbo.auth;

import java.time.Clock;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.nimbo.account.Account;
import com.nimbo.account.AccountService;
import com.nimbo.account.SimulationFunds;
import com.nimbo.auth.LoginException.Code;

/**
 * Cadastro: cria a conta, o lançamento de abertura e o login dono dela na mesma transação. Se o e-mail já
 * existir, inclusive numa corrida entre dois cadastros iguais, nada fica gravado.
 */
@Service
public class RegistrationService {

    private final AccountService accounts;
    private final SimulationFunds funds;
    private final UserLoginRepository logins;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;
    private final TransactionTemplate transaction;

    public RegistrationService(AccountService accounts, UserLoginRepository logins, PasswordEncoder passwordEncoder,
                               Clock clock, PlatformTransactionManager transactionManager, SimulationFunds funds) {
        this.accounts = accounts;
        this.funds = funds;
        this.logins = logins;
        this.passwordEncoder = passwordEncoder;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public record NewUser(String email, String holderName, String password, String passwordConfirmation) {
        @Override
        public String toString() {
            return "NewUser[email=" + email + ", password=***]";
        }
    }

    /** Valida, calcula o hash fora da transação (o BCrypt é lento) e grava conta + login juntos. */
    public UserLogin register(NewUser user) {
        String email = Credentials.requireValidEmail(user.email());
        String name = Credentials.requireValidName(user.holderName());
        Credentials.requireValidPassword(user.password(), user.passwordConfirmation(), email);
        String hash = passwordEncoder.encode(user.password());
        try {
            return transaction.execute(status -> {
                if (logins.existsByEmail(email)) {
                    throw taken();
                }
                Account account = accounts.openRegistered(name, funds.initialBalanceCents());
                // saveAndFlush: a restrição de e-mail único do banco é conferida ainda nesta transação.
                return logins.saveAndFlush(new UserLogin(account.getAccountId(), email, hash, clock.instant()));
            });
        } catch (DataIntegrityViolationException race) {
            // Outro cadastro com o mesmo e-mail chegou antes; a transação inteira (conta inclusive) foi desfeita.
            throw taken();
        }
    }

    private static LoginException taken() {
        return new LoginException(Code.REGISTRATION_REJECTED,
                "This e-mail cannot be used. Choose another internal @nimbo.com address.");
    }
}
