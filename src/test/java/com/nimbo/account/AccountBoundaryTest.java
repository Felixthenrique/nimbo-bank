package com.nimbo.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Modifier;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
class AccountBoundaryTest {

    @Autowired
    AccountService accounts;

    @Autowired
    TransactionTemplate transaction;

    @Test
    void persistenceIsInternalAndOpeningReturnsAnImmutableReference() {
        assertThat(Modifier.isPublic(Account.class.getModifiers())).isFalse();
        assertThat(Modifier.isPublic(AccountRepository.class.getModifiers())).isFalse();
        assertThat(Modifier.isPublic(SimulationFunds.class.getModifiers())).isFalse();
        AccountReference account = accounts.open("Titular de teste");
        assertThat(account.holderName()).isEqualTo("Titular de teste");
        assertThat(accounts.holderName(account.accountId())).isEqualTo(account.holderName());
        assertThat(accounts.balance(account.accountId())).contains(0);
        accounts.requireExisting(account.accountId());
    }

    @Test
    void accountChecksPreserveNotFoundAndRelatedChangesRequireAnExistingTransaction() {
        UUID missing = UUID.randomUUID();
        assertThatThrownBy(() -> accounts.requireExisting(missing)).isInstanceOf(AccountNotFoundException.class);
        assertThatThrownBy(() -> accounts.holderName(missing)).isInstanceOf(AccountNotFoundException.class);
        UUID id = accounts.open("Titular de teste").accountId();
        // O contexto transacional do Pix tem que continuar ativo enquanto altera as chaves.
        assertThatThrownBy(() -> accounts.lockForRelatedChanges(id))
                .isInstanceOf(IllegalTransactionStateException.class);
        transaction.executeWithoutResult(status -> accounts.lockForRelatedChanges(id));
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> accounts.lockForRelatedChanges(missing)))
                .isInstanceOf(AccountNotFoundException.class);
    }
}
