package com.nimbo.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;

import com.nimbo.account.OperationRejectedException.Reason;
import com.nimbo.pix.PixKeyType;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AccountTest {

    @Test
    void depositAddsToBalance() {
        Account account = new Account(0);

        Transaction entry = account.deposit(1_500);

        assertThat(account.getBalanceCents()).isEqualTo(1_500);
        assertThat(entry.type()).isEqualTo(TransactionType.DEPOSIT);
        assertThat(entry.amountCents()).isEqualTo(1_500);
        assertThat(entry.balanceAfterCents()).isEqualTo(1_500);
        assertThat(entry.counterpartyAccountId()).isNull();
        assertThat(account.statement().transactions()).containsExactly(entry);
    }

    @Test
    void withdrawSubtractsFromBalance() {
        Account account = new Account(1_000);

        Transaction entry = account.withdraw(400);

        assertThat(account.getBalanceCents()).isEqualTo(600);
        assertThat(entry.type()).isEqualTo(TransactionType.WITHDRAWAL);
        assertThat(entry.balanceAfterCents()).isEqualTo(600);
    }

    @Test
    void withdrawAllowsWholeBalance() {
        Account account = new Account(1_000);
        account.withdraw(1_000);
        assertThat(account.getBalanceCents()).isZero();
    }

    @Test
    void withdrawRejectsInsufficientFunds() {
        Account account = new Account(1_000);

        assertThatThrownBy(() -> account.withdraw(1_001))
                .isInstanceOf(OperationRejectedException.class)
                .extracting(e -> ((OperationRejectedException) e).getReason())
                .isEqualTo(Reason.INSUFFICIENT_FUNDS);

        assertThat(account.getBalanceCents()).isEqualTo(1_000);
        assertThat(account.statement().transactions()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, Integer.MIN_VALUE})
    void rejectsNonPositiveAmounts(int amount) {
        Account account = new Account(1_000);
        Account other = new Account(0);

        assertThatThrownBy(() -> account.deposit(amount))
                .isInstanceOf(InvalidAmountException.class);
        assertThatThrownBy(() -> account.withdraw(amount))
                .isInstanceOf(InvalidAmountException.class);
        assertThatThrownBy(() -> account.transferTo(other, amount))
                .isInstanceOf(InvalidAmountException.class);

        assertThat(account.getBalanceCents()).isEqualTo(1_000);
        assertThat(other.getBalanceCents()).isZero();
        assertThat(account.statement().transactions()).isEmpty();
    }

    @Test
    void depositRejectsOverflow() {
        Account account = new Account(Integer.MAX_VALUE - 10);

        account.deposit(10); // Reaching the exact limit is allowed.
        assertThatThrownBy(() -> account.deposit(1))
                .isInstanceOf(OperationRejectedException.class)
                .extracting(e -> ((OperationRejectedException) e).getReason())
                .isEqualTo(Reason.BALANCE_LIMIT_EXCEEDED);

        assertThat(account.getBalanceCents()).isEqualTo(Integer.MAX_VALUE);
        assertThat(account.statement().transactions()).hasSize(1);
    }

    @Test
    void transferMovesMoney() {
        Account alice = new Account(10_000);
        Account bob = new Account(5_000);

        Transaction debit = alice.transferTo(bob, 2_000);

        assertThat(alice.getBalanceCents()).isEqualTo(8_000);
        assertThat(bob.getBalanceCents()).isEqualTo(7_000);

        assertThat(debit.type()).isEqualTo(TransactionType.TRANSFER_OUT);
        assertThat(debit.counterpartyAccountId()).isEqualTo(bob.getAccountId());
        assertThat(debit.balanceAfterCents()).isEqualTo(8_000);

        Transaction credit = bob.statement().transactions().getFirst();
        assertThat(credit.type()).isEqualTo(TransactionType.TRANSFER_IN);
        assertThat(credit.counterpartyAccountId()).isEqualTo(alice.getAccountId());
        assertThat(credit.balanceAfterCents()).isEqualTo(7_000);
        assertThat(credit.transactionId()).isEqualTo(debit.transactionId());
    }

    @Test
    void transferRejectsInsufficientFunds() {
        Account alice = new Account(1_000);
        Account bob = new Account(0);

        assertThatThrownBy(() -> alice.transferTo(bob, 1_001))
                .isInstanceOf(OperationRejectedException.class)
                .extracting(e -> ((OperationRejectedException) e).getReason())
                .isEqualTo(Reason.INSUFFICIENT_FUNDS);

        assertThat(alice.statement())
                .satisfies(
                        statement -> {
                            assertThat(statement.balanceCents()).isEqualTo(1_000);
                            assertThat(statement.transactions()).isEmpty();
                        });
        assertThat(bob.statement())
                .satisfies(
                        statement -> {
                            assertThat(statement.balanceCents()).isZero();
                            assertThat(statement.transactions()).isEmpty();
                        });
    }

    @Test
    void transferRejectsDestinationOverflow() {
        Account alice = new Account(1_000);
        Account nearLimit = new Account(Integer.MAX_VALUE - 1);

        assertThatThrownBy(() -> alice.transferTo(nearLimit, 2))
                .isInstanceOf(OperationRejectedException.class)
                .extracting(e -> ((OperationRejectedException) e).getReason())
                .isEqualTo(Reason.BALANCE_LIMIT_EXCEEDED);

        // The source account must not have been debited.
        assertThat(alice.getBalanceCents()).isEqualTo(1_000);
        assertThat(nearLimit.getBalanceCents()).isEqualTo(Integer.MAX_VALUE - 1);
        assertThat(alice.statement().transactions()).isEmpty();
        assertThat(nearLimit.statement().transactions()).isEmpty();
    }

    @Test
    void transferRejectsSameAccount() {
        Account alice = new Account(1_000);

        assertThatThrownBy(() -> alice.transferTo(alice, 100))
                .isInstanceOf(OperationRejectedException.class)
                .extracting(e -> ((OperationRejectedException) e).getReason())
                .isEqualTo(Reason.SELF_TRANSFER);

        assertThat(alice.getBalanceCents()).isEqualTo(1_000);
        assertThat(alice.statement().transactions()).isEmpty();
    }

    @Test
    void transferRejectsNullDestination() {
        Account alice = new Account(1_000);
        assertThatThrownBy(() -> alice.transferTo(null, 100))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(alice.getBalanceCents()).isEqualTo(1_000);
    }

    @Test
    void rejectsNegativeInitialBalance() {
        assertThatThrownBy(() -> new Account(-1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void statementListsEntriesInOrder() {
        Account alice = new Account(0);
        Account bob = new Account(0);
        alice.deposit(1_000);
        alice.withdraw(300);
        alice.transferTo(bob, 200);
        bob.transferTo(alice, 50);

        Statement statement = alice.statement();

        assertThat(statement.balanceCents()).isEqualTo(550);
        assertThat(statement.transactions())
                .extracting(
                        Transaction::type, Transaction::amountCents, Transaction::balanceAfterCents)
                .containsExactly(
                        tuple(TransactionType.DEPOSIT, 1_000, 1_000),
                        tuple(TransactionType.WITHDRAWAL, 300, 700),
                        tuple(TransactionType.TRANSFER_OUT, 200, 500),
                        tuple(TransactionType.TRANSFER_IN, 50, 550));
        // Statement consumers must not be able to modify the account's history.
        assertThatThrownBy(() -> statement.transactions().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void transferRecordsNamesKeyAndDescriptionOnBothSides() {
        Account alice = new Account(5_000, "Lia Cirro");
        Account bob = new Account(0, "Tomás Cúmulo");

        Transaction debit =
                alice.transferTo(
                        bob,
                        1_200,
                        new TransferNote(PixKeyType.EMAIL, "tomas@nimbo.test", "Almoço de sexta"));

        assertThat(debit.counterpartyName()).isEqualTo("Tomás Cúmulo");
        assertThat(debit.pixKeyType()).isEqualTo(PixKeyType.EMAIL);
        assertThat(debit.pixKey()).isEqualTo("tomas@nimbo.test");
        assertThat(debit.description()).isEqualTo("Almoço de sexta");
        assertThat(debit.counterpartyAccountId()).isNull();

        Transaction credit = bob.statement().transactions().getFirst();
        assertThat(credit.counterpartyName()).isEqualTo("Lia Cirro");
        assertThat(credit.counterpartyAccountId()).isNull();
        assertThat(credit.description()).isEqualTo("Almoço de sexta");
        assertThat(credit.pixKey()).isEqualTo("tomas@nimbo.test");
        assertThat(bob.statement().holderName()).isEqualTo("Tomás Cúmulo");
    }

    @Test
    void plainOperationsHaveNoTransferMetadata() {
        Account alice = new Account(0, "Lia Cirro");
        Account bob = new Account(0);
        Transaction deposit = alice.deposit(1_000);
        Transaction debit = alice.transferTo(bob, 100);

        assertThat(deposit.counterpartyName()).isNull();
        assertThat(deposit.description()).isNull();
        assertThat(debit.counterpartyName()).isEqualTo("Conta de teste");
        assertThat(debit.pixKey()).isNull();
    }

    @Test
    void rejectsBlankHolderName() {
        assertThatThrownBy(() -> new Account(0, " ")).isInstanceOf(IllegalArgumentException.class);
    }
}
