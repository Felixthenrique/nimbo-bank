package com.nimbo.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

// Inicia as tarefas simultaneamente para simular concorrência. O limite de tempo ajuda a detectar deadlocks.
class AccountConcurrencyTest {

    private static final int THREADS = 32;

    @RepeatedTest(5)
    void oppositeTransfers() throws Exception {
        Account a = new Account(1_000_000);
        Account b = new Account(1_000_000);
        int transfersEachWay = 5_000;

        List<Runnable> tasks = new ArrayList<>();
        for (int i = 0; i < transfersEachWay; i++) {
            tasks.add(() -> a.transferTo(b, 1));
            tasks.add(() -> b.transferTo(a, 1));
        }
        runConcurrently(tasks);

        // Mesmo número de transferências de 1 centavo em cada sentido: saldos voltam ao início.
        assertThat(a.getBalanceCents()).isEqualTo(1_000_000);
        assertThat(b.getBalanceCents()).isEqualTo(1_000_000);
        assertThat(a.statement().transactions()).hasSize(2 * transfersEachWay);
        assertThat(b.statement().transactions()).hasSize(2 * transfersEachWay);
    }

    @RepeatedTest(5)
    void concurrentWithdrawals() throws Exception {
        Account account = new Account(1_000);
        AtomicInteger accepted = new AtomicInteger();
        AtomicInteger refused = new AtomicInteger();

        List<Runnable> tasks = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            tasks.add(() -> {
                try {
                    account.withdraw(100);
                    accepted.incrementAndGet();
                } catch (OperationRejectedException e) {
                    assertThat(e.getReason()).isEqualTo(OperationRejectedException.Reason.INSUFFICIENT_FUNDS);
                    refused.incrementAndGet();
                }
            });
        }
        runConcurrently(tasks);

        // Com saldo de 1000 centavos, apenas 10 saques de 100 podem ser aceitos.
        assertThat(accepted).hasValue(10);
        assertThat(refused).hasValue(90);
        assertThat(account.getBalanceCents()).isZero();
        assertThat(account.statement().transactions()).hasSize(10);
    }

    @Test
    void concurrentDeposits() throws Exception {
        Account account = new Account(0);
        List<Runnable> tasks = new ArrayList<>();
        for (int i = 0; i < 10_000; i++) {
            tasks.add(() -> account.deposit(7));
        }
        runConcurrently(tasks);

        assertThat(account.getBalanceCents()).isEqualTo(70_000);
        assertThat(account.statement().transactions()).hasSize(10_000);
    }

    @RepeatedTest(3)
    void randomTransfers() throws Exception {
        int accountCount = 6;
        int initialCents = 10_000;
        List<Account> accounts = new ArrayList<>();
        for (int i = 0; i < accountCount; i++) {
            accounts.add(new Account(initialCents));
        }

        List<Runnable> tasks = new ArrayList<>();
        for (int i = 0; i < 20_000; i++) {
            tasks.add(() -> {
                ThreadLocalRandom random = ThreadLocalRandom.current();
                Account from = accounts.get(random.nextInt(accountCount));
                Account to = accounts.get(random.nextInt(accountCount));
                try {
                    from.transferTo(to, 1 + random.nextInt(500));
                } catch (OperationRejectedException expected) {
                    // Saldo insuficiente ou mesma conta: resultado válido, desde que sem efeito.
                }
            });
        }
        runConcurrently(tasks);

        long total = 0;
        for (Account account : accounts) {
            Statement statement = account.statement();
            assertThat(statement.balanceCents()).isNotNegative();
            // Confere se a soma dos lançamentos corresponde ao saldo atual.
            long replayed = initialCents;
            for (Transaction entry : statement.transactions()) {
                replayed += entry.type() == TransactionType.TRANSFER_IN ? entry.amountCents() : -entry.amountCents();
                assertThat(entry.balanceAfterCents()).isEqualTo((int) replayed);
            }
            assertThat(replayed).isEqualTo(statement.balanceCents());
            total += statement.balanceCents();
        }
        assertThat(total).as("dinheiro não é criado nem destruído").isEqualTo((long) initialCents * accountCount);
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
            assertThat(pool.awaitTermination(30, TimeUnit.SECONDS))
                    .as("tarefas terminaram (timeout aqui indica deadlock)").isTrue();
        } finally {
            pool.shutdownNow();
        }
        assertThat(failures).isEmpty();
    }
}
