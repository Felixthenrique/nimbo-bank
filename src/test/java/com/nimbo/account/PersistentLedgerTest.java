package com.nimbo.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import com.nimbo.pix.PixKeyType;

// Saldo e extrato no PostgreSQL de teste: concorrência real entre conexões, rollback e as
// restrições do banco que repetem as regras de Account. Cada teste usa contas novas.
@SpringBootTest
class PersistentLedgerTest {

    private static final int THREADS = 16;

    @Autowired
    AccountService service;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate transaction;

    private UUID accountWith(int cents) {
        UUID id = service.open("Conta Teste").getAccountId();
        if (cents > 0) {
            service.deposit(id, cents);
        }
        return id;
    }

    // Ordem e transações

    @Test
    void statementKeepsOrderAndBothSidesShareTheTransactionId() {
        UUID alice = accountWith(0);
        UUID bob = accountWith(0);
        service.deposit(alice, 1_000);
        service.withdraw(alice, 300);
        Transaction debit = service.transfer(alice, bob, 200, TransferNote.NONE);
        service.transfer(bob, alice, 50, TransferNote.NONE);

        Statement statement = service.statement(alice);
        assertThat(statement.balanceCents()).isEqualTo(550);
        assertThat(statement.transactions())
                .extracting(Transaction::type, Transaction::amountCents, Transaction::balanceAfterCents)
                .containsExactly(
                        tuple(TransactionType.DEPOSIT, 1_000, 1_000),
                        tuple(TransactionType.WITHDRAWAL, 300, 700),
                        tuple(TransactionType.TRANSFER_OUT, 200, 500),
                        tuple(TransactionType.TRANSFER_IN, 50, 550));
        // A resposta da operação é exatamente o que o extrato mostra depois.
        assertThat(statement.transactions().get(2)).isEqualTo(debit);
        Transaction credit = service.statement(bob).transactions().getFirst();
        assertThat(credit.transactionId()).isEqualTo(debit.transactionId());
        assertThat(credit.counterpartyAccountId()).isEqualTo(alice);
    }

    @Test
    void pixTransferHidesTheAccountIdButTheLedgerKeepsIt() {
        UUID alice = accountWith(1_000);
        UUID bob = accountWith(0);
        Transaction debit = service.transfer(alice, bob, 100,
                new TransferNote(PixKeyType.EMAIL, "bob@nimbo.test", "Café"));

        assertThat(debit.counterpartyAccountId()).isNull();
        assertThat(service.statement(bob).transactions().getFirst())
                .satisfies(credit -> {
                    assertThat(credit.counterpartyAccountId()).isNull();
                    assertThat(credit.pixKey()).isEqualTo("bob@nimbo.test");
                    assertThat(credit.description()).isEqualTo("Café");
                });
        assertThat(jdbc.queryForObject("select counterparty_account_id from ledger_entries "
                + "where account_id = ? and transaction_id = ?", UUID.class, alice, debit.transactionId()))
                .isEqualTo(bob);
    }

    @Test
    void selfTransferAndUnknownAccountsWriteNothing() {
        UUID alice = accountWith(1_000);
        assertThatThrownBy(() -> service.transfer(alice, alice, 100, TransferNote.NONE))
                .isInstanceOfSatisfying(OperationRejectedException.class,
                        e -> assertThat(e.getReason()).isEqualTo(OperationRejectedException.Reason.SELF_TRANSFER));
        assertThatThrownBy(() -> service.transfer(alice, UUID.randomUUID(), 100, TransferNote.NONE))
                .isInstanceOf(AccountNotFoundException.class);
        assertThatThrownBy(() -> service.deposit(UUID.randomUUID(), 100)).isInstanceOf(AccountNotFoundException.class);
        assertUnchanged(alice, 1_000, 1);
    }

    // Rollback

    @Test
    void failureAfterTheTransferUndoesBalancesAndBothEntries() {
        UUID alice = accountWith(1_000);
        UUID bob = accountWith(0);

        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            service.transfer(alice, bob, 400, TransferNote.NONE);
            throw new IllegalStateException("falha simulada depois da transferência");
        })).isInstanceOf(IllegalStateException.class);

        assertUnchanged(alice, 1_000, 1);
        assertUnchanged(bob, 0, 0);
    }

    @Test
    void databaseErrorInTheMiddleOfATransferLeavesNoPartialWrite() {
        UUID alice = accountWith(1_000);
        UUID bob = accountWith(0);
        // Descrição maior que a coluna: o banco recusa o lançamento depois de os saldos já terem mudado em memória.
        TransferNote tooLong = new TransferNote(null, null, "x".repeat(141));

        assertThatThrownBy(() -> service.transfer(alice, bob, 400, tooLong))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertUnchanged(alice, 1_000, 1);
        assertUnchanged(bob, 0, 0);
        // A conexão volta ao pool saudável: a próxima operação funciona.
        service.transfer(alice, bob, 400, TransferNote.NONE);
        assertUnchanged(alice, 600, 2);
    }

    @Test
    void databaseConstraintsRepeatTheDomainRules() {
        UUID alice = accountWith(100);
        assertThatThrownBy(() -> jdbc.update("update accounts set balance_cents = -1 where account_id = ?", alice))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("update accounts set balance_cents = balance_cents + 2147483647 "
                + "where account_id = ?", alice))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("insert into ledger_entries (account_id, transaction_id, type, "
                + "amount_cents, balance_after_cents, occurred_at) values (?, ?, 'DEPOSIT', 0, 100, now())",
                alice, UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
        // Transferência sem a outra parte também é recusada.
        assertThatThrownBy(() -> jdbc.update("insert into ledger_entries (account_id, transaction_id, type, "
                + "amount_cents, balance_after_cents, occurred_at) values (?, ?, 'TRANSFER_OUT', 1, 99, now())",
                alice, UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertUnchanged(alice, 100, 1);
    }

    // Concorrência entre conexões diferentes

    @RepeatedTest(3)
    void oppositeTransfersNeitherDeadlockNorLoseUpdates() throws Exception {
        UUID a = accountWith(100_000);
        UUID b = accountWith(100_000);
        int eachWay = 300;
        List<Runnable> tasks = new ArrayList<>();
        for (int i = 0; i < eachWay; i++) {
            tasks.add(() -> service.transfer(a, b, 1, TransferNote.NONE));
            tasks.add(() -> service.transfer(b, a, 1, TransferNote.NONE));
        }
        runConcurrently(tasks);

        assertUnchanged(a, 100_000, 1 + 2 * eachWay);
        assertUnchanged(b, 100_000, 1 + 2 * eachWay);
    }

    @RepeatedTest(3)
    void concurrentWithdrawalsNeverOverdraw() throws Exception {
        UUID account = accountWith(1_000);
        AtomicInteger accepted = new AtomicInteger();
        List<Runnable> tasks = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            tasks.add(() -> {
                try {
                    service.withdraw(account, 100);
                    accepted.incrementAndGet();
                } catch (OperationRejectedException e) {
                    assertThat(e.getReason()).isEqualTo(OperationRejectedException.Reason.INSUFFICIENT_FUNDS);
                }
            });
        }
        runConcurrently(tasks);

        assertThat(accepted).hasValue(10);
        assertUnchanged(account, 0, 11);
    }

    @Test
    void concurrentDepositsAreNotLost() throws Exception {
        UUID account = accountWith(0);
        List<Runnable> tasks = new ArrayList<>();
        for (int i = 0; i < 1_000; i++) {
            tasks.add(() -> service.deposit(account, 7));
        }
        runConcurrently(tasks);
        assertUnchanged(account, 7_000, 1_000);
    }

    @RepeatedTest(2)
    void randomTransfersKeepEveryLedgerConsistent() throws Exception {
        int accountCount = 6;
        int initialCents = 10_000;
        List<UUID> accounts = new ArrayList<>();
        for (int i = 0; i < accountCount; i++) {
            accounts.add(accountWith(initialCents));
        }
        List<Runnable> tasks = new ArrayList<>();
        for (int i = 0; i < 1_500; i++) {
            tasks.add(() -> {
                ThreadLocalRandom random = ThreadLocalRandom.current();
                UUID from = accounts.get(random.nextInt(accountCount));
                UUID to = accounts.get(random.nextInt(accountCount));
                try {
                    service.transfer(from, to, 1 + random.nextInt(500), TransferNote.NONE);
                } catch (OperationRejectedException expected) {
                    // Saldo insuficiente ou mesma conta: válido, desde que sem efeito.
                }
            });
        }
        runConcurrently(tasks);

        long total = 0;
        for (UUID id : accounts) {
            Statement statement = service.statement(id);
            // Refaz o saldo seguindo a ordem do extrato: cada balanceAfterCents precisa bater.
            long replayed = 0;
            for (Transaction entry : statement.transactions()) {
                boolean credit = entry.type() == TransactionType.DEPOSIT || entry.type() == TransactionType.TRANSFER_IN;
                replayed += credit ? entry.amountCents() : -entry.amountCents();
                assertThat(entry.balanceAfterCents()).isEqualTo((int) replayed);
            }
            assertThat(replayed).isEqualTo(statement.balanceCents()).isNotNegative();
            total += statement.balanceCents();
        }
        assertThat(total).as("dinheiro não é criado nem destruído").isEqualTo((long) initialCents * accountCount);

        // Toda transferência tem exatamente dois lados, de mesmo valor, em contas diferentes.
        Integer unpaired = jdbc.queryForObject("""
                select count(*) from (
                    select transaction_id from ledger_entries
                    where account_id = any (?::uuid[]) and type in ('TRANSFER_OUT', 'TRANSFER_IN')
                    group by transaction_id
                    having count(*) <> 2 or count(distinct amount_cents) <> 1
                        or count(*) filter (where type = 'TRANSFER_OUT') <> 1) broken""",
                Integer.class, (Object) accounts.stream().map(UUID::toString).toArray(String[]::new));
        assertThat(unpaired).isZero();
    }

    private void assertUnchanged(UUID id, int balance, int entries) {
        Statement statement = service.statement(id);
        assertThat(statement.balanceCents()).isEqualTo(balance);
        assertThat(statement.transactions()).hasSize(entries);
        assertThat(jdbc.queryForObject("select count(*) from ledger_entries where account_id = ?", Integer.class, id))
                .isEqualTo(entries);
    }

    private static void runConcurrently(List<Runnable> tasks) throws InterruptedException {
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
        try {
            for (Runnable task : tasks) {
                pool.execute(() -> {
                    try {
                        start.await();
                        task.run();
                    } catch (Throwable error) {
                        failures.add(error);
                    }
                });
            }
            start.countDown();
            pool.shutdown();
            assertThat(pool.awaitTermination(120, TimeUnit.SECONDS))
                    .as("tarefas terminaram (timeout aqui indica deadlock)").isTrue();
        } finally {
            pool.shutdownNow();
        }
        // Um deadlock detectado pelo PostgreSQL apareceria aqui como exceção.
        assertThat(failures).isEmpty();
    }
}
