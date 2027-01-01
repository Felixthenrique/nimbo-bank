package com.nimbo.pix;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbo.account.AccountNotFoundException;
import com.nimbo.account.AccountService;
import com.nimbo.pix.PixException.Code;

import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

// Key registry in the PostgreSQL test database. Each test creates new accounts and values because
// the database
// retains all records between runs; nothing is deleted afterward.
@SpringBootTest
class PixKeyRegistryTest {

    @Autowired PixKeyRegistry registry;

    @Autowired AccountService accounts;

    @Autowired JdbcTemplate jdbc;

    @Autowired TransactionTemplate transaction;

    private UUID newAccount() {
        return accounts.open("Titular Teste").accountId();
    }

    @Test
    void keyIsUniqueAcrossAccounts() {
        UUID alice = newAccount();
        UUID bob = newAccount();
        String email = FreshKeys.email("ana");
        registry.register(alice, PixKeyType.EMAIL, email);

        assertThatThrownBy(() -> registry.register(bob, PixKeyType.EMAIL, email))
                .isInstanceOf(PixException.class)
                .extracting(e -> ((PixException) e).getCode())
                .isEqualTo(Code.PIX_KEY_ALREADY_REGISTERED);
        assertThatThrownBy(() -> registry.register(alice, PixKeyType.EMAIL, email))
                .hasMessageContaining("this account");

        assertThat(registry.keysOf(alice)).hasSize(1);
        assertThat(registry.keysOf(bob)).isEmpty();
    }

    @Test
    void listsOnlyOwnKeys() {
        UUID alice = newAccount();
        UUID bob = newAccount();
        registry.register(alice, PixKeyType.CPF, FreshKeys.cpf());
        PixKey random = registry.registerRandom(alice);
        registry.register(bob, PixKeyType.PHONE, FreshKeys.phone());

        assertThat(registry.keysOf(alice))
                .extracting(PixKey::type)
                .containsExactlyInAnyOrder(PixKeyType.CPF, PixKeyType.RANDOM);
        assertThat(random.value()).matches("[0-9a-f-]{36}");
        assertThat(registry.find(random.value())).contains(random);
    }

    @Test
    void enforcesLimitPerAccount() {
        UUID alice = newAccount();
        for (int i = 0; i < PixKeyRegistry.MAX_KEYS_PER_ACCOUNT; i++) {
            registry.registerRandom(alice);
        }
        String extra = FreshKeys.email("extra");
        assertThatThrownBy(() -> registry.register(alice, PixKeyType.EMAIL, extra))
                .extracting(e -> ((PixException) e).getCode())
                .isEqualTo(Code.PIX_KEY_LIMIT_REACHED);
        assertThatThrownBy(() -> registry.registerRandom(alice)).isInstanceOf(PixException.class);
        assertThat(registry.find(extra)).isEmpty();
    }

    @Test
    void removesOnlyOwnKeyAndFreesValue() {
        UUID alice = newAccount();
        UUID bob = newAccount();
        String email = FreshKeys.email("ana");
        PixKey key = registry.register(alice, PixKeyType.EMAIL, email);

        assertThatThrownBy(() -> registry.remove(bob, key.keyId()))
                .extracting(e -> ((PixException) e).getCode())
                .isEqualTo(Code.PIX_KEY_NOT_FOUND);
        assertThat(registry.find(email)).contains(key);

        registry.remove(alice, key.keyId());
        assertThat(registry.find(email)).isEmpty();
        PixKey again = registry.register(bob, PixKeyType.EMAIL, email);
        assertThat(again.type()).isEqualTo(PixKeyType.EMAIL);
        // Re-registration produces another keyId, so Pix confirmed against the old registration is
        // rejected.
        assertThat(again.keyId()).isNotEqualTo(key.keyId());
    }

    @Test
    void sameAccountRegisteringAgainAlsoGetsANewKeyId() {
        UUID alice = newAccount();
        String email = FreshKeys.email("de.novo");
        PixKey first = registry.register(alice, PixKeyType.EMAIL, email);
        registry.remove(alice, first.keyId());
        PixKey second = registry.register(alice, PixKeyType.EMAIL, email);
        assertThat(second.keyId()).isNotEqualTo(first.keyId());
        assertThat(registry.find(email)).contains(second);
    }

    @Test
    void unknownAccountCannotRegisterKeys() {
        UUID ghost = UUID.randomUUID();
        assertThatThrownBy(
                        () ->
                                registry.register(
                                        ghost, PixKeyType.EMAIL, FreshKeys.email("fantasma")))
                .isInstanceOf(AccountNotFoundException.class);
        assertThatThrownBy(() -> registry.registerRandom(ghost))
                .isInstanceOf(AccountNotFoundException.class);
    }

    @Test
    void storedKeyMatchesWhatTheApiReturned() {
        UUID alice = newAccount();
        PixKey key = registry.register(alice, PixKeyType.CPF, FreshKeys.cpf());
        PixKey read = registry.find(key.value()).orElseThrow();
        // Identical timestamp precision in the response and persisted record.
        assertThat(read).isEqualTo(key);
        assertThat(read.createdAt()).isBeforeOrEqualTo(Instant.now());
    }

    // Uniqueness is enforced by the database, not just application code: a direct INSERT with a
    // duplicate value is rejected.
    @Test
    void databaseRejectsDuplicateValueEvenOutsideTheRegistry() {
        UUID alice = newAccount();
        UUID bob = newAccount();
        String email = FreshKeys.email("direto");
        registry.register(alice, PixKeyType.EMAIL, email);

        assertThatThrownBy(
                        () ->
                                jdbc.update(
                                        "insert into pix_keys (key_id, account_id, type, key_value,"
                                            + " created_at) values (?, ?, 'EMAIL', ?, now())",
                                        UUID.randomUUID(),
                                        bob,
                                        email))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(registry.keysOf(bob)).isEmpty();
    }

    // A duplicate value does not invalidate the transaction; the caller can try another value and
    // commit.
    @Test
    void conflictInsideATransactionDoesNotForceRollback() {
        UUID alice = newAccount();
        UUID bob = newAccount();
        String taken = FreshKeys.email("ocupado");
        registry.register(alice, PixKeyType.EMAIL, taken);
        String free = FreshKeys.email("livre");

        PixKey saved =
                transaction.execute(
                        status -> {
                            assertThat(registry.tryRegister(bob, PixKeyType.EMAIL, taken))
                                    .isEmpty();
                            return registry.tryRegister(bob, PixKeyType.EMAIL, free).orElseThrow();
                        });

        assertThat(registry.keysOf(bob)).containsExactly(saved);
        assertThat(registry.find(taken).orElseThrow().accountId()).isEqualTo(alice);
    }

    @RepeatedTest(5)
    void concurrentRegistrationOfSameKeyHasOneWinner() throws Exception {
        List<UUID> owners = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            owners.add(newAccount());
        }
        String disputed = FreshKeys.email("disputada");
        AtomicInteger accepted = new AtomicInteger();
        AtomicInteger refused = new AtomicInteger();

        runConcurrently(
                owners.stream()
                        .<Runnable>map(
                                owner ->
                                        () -> {
                                            try {
                                                registry.register(
                                                        owner, PixKeyType.EMAIL, disputed);
                                                accepted.incrementAndGet();
                                            } catch (PixException e) {
                                                assertThat(e.getCode())
                                                        .isEqualTo(Code.PIX_KEY_ALREADY_REGISTERED);
                                                refused.incrementAndGet();
                                            }
                                        })
                        .toList());

        assertThat(accepted).hasValue(1);
        assertThat(refused).hasValue(owners.size() - 1);
        assertThat(owners.stream().mapToInt(owner -> registry.keysOf(owner).size()).sum())
                .isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from pix_keys where key_value = ?",
                                Integer.class,
                                disputed))
                .isEqualTo(1);
    }

    @RepeatedTest(5)
    void concurrentRegistrationNeverExceedsLimit() throws Exception {
        UUID alice = newAccount();
        List<Runnable> tasks = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            String value = FreshKeys.email("chave" + i);
            tasks.add(
                    () -> {
                        try {
                            registry.register(alice, PixKeyType.EMAIL, value);
                        } catch (PixException e) {
                            assertThat(e.getCode()).isEqualTo(Code.PIX_KEY_LIMIT_REACHED);
                        }
                    });
            tasks.add(
                    () -> {
                        try {
                            registry.registerRandom(alice);
                        } catch (PixException e) {
                            assertThat(e.getCode()).isEqualTo(Code.PIX_KEY_LIMIT_REACHED);
                        }
                    });
        }
        runConcurrently(tasks);

        assertThat(registry.keysOf(alice)).hasSize(PixKeyRegistry.MAX_KEYS_PER_ACCOUNT);
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from pix_keys where account_id = ?",
                                Integer.class,
                                alice))
                .isEqualTo(PixKeyRegistry.MAX_KEYS_PER_ACCOUNT);
    }

    private static void runConcurrently(List<Runnable> tasks) throws InterruptedException {
        ExecutorService pool = Executors.newFixedThreadPool(16);
        CountDownLatch start = new CountDownLatch(1);
        List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
        try {
            for (Runnable task : tasks) {
                pool.execute(
                        () -> {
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
            assertThat(pool.awaitTermination(60, TimeUnit.SECONDS)).isTrue();
        } finally {
            pool.shutdownNow();
        }
        assertThat(failures).isEmpty();
    }
}
