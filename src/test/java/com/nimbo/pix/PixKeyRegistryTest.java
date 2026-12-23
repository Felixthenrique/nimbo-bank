package com.nimbo.pix;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

import com.nimbo.pix.PixException.Code;

class PixKeyRegistryTest {

    final PixKeyRegistry registry = new PixKeyRegistry();
    final UUID alice = UUID.randomUUID();
    final UUID bob = UUID.randomUUID();

    @Test
    void keyIsUniqueAcrossAccounts() {
        registry.register(alice, PixKeyType.EMAIL, "ana@nimbo.test");

        assertThatThrownBy(() -> registry.register(bob, PixKeyType.EMAIL, "ana@nimbo.test"))
                .isInstanceOf(PixException.class)
                .extracting(e -> ((PixException) e).getCode())
                .isEqualTo(Code.PIX_KEY_ALREADY_REGISTERED);
        assertThatThrownBy(() -> registry.register(alice, PixKeyType.EMAIL, "ana@nimbo.test"))
                .hasMessageContaining("this account");

        assertThat(registry.keysOf(alice)).hasSize(1);
        assertThat(registry.keysOf(bob)).isEmpty();
    }

    @Test
    void listsOnlyOwnKeys() {
        registry.register(alice, PixKeyType.CPF, "12345678909");
        PixKey random = registry.registerRandom(alice);
        registry.register(bob, PixKeyType.PHONE, "+5511987654321");

        assertThat(registry.keysOf(alice)).extracting(PixKey::type)
                .containsExactlyInAnyOrder(PixKeyType.CPF, PixKeyType.RANDOM);
        assertThat(random.value()).matches("[0-9a-f-]{36}");
        assertThat(registry.find(random.value())).contains(random);
    }

    @Test
    void enforcesLimitPerAccount() {
        for (int i = 0; i < PixKeyRegistry.MAX_KEYS_PER_ACCOUNT; i++) {
            registry.registerRandom(alice);
        }
        assertThatThrownBy(() -> registry.register(alice, PixKeyType.EMAIL, "extra@nimbo.test"))
                .extracting(e -> ((PixException) e).getCode())
                .isEqualTo(Code.PIX_KEY_LIMIT_REACHED);
        assertThatThrownBy(() -> registry.registerRandom(alice)).isInstanceOf(PixException.class);
        assertThat(registry.find("extra@nimbo.test")).isEmpty();
    }

    @Test
    void removesOnlyOwnKeyAndFreesValue() {
        PixKey key = registry.register(alice, PixKeyType.EMAIL, "ana@nimbo.test");

        assertThatThrownBy(() -> registry.remove(bob, key.keyId()))
                .extracting(e -> ((PixException) e).getCode())
                .isEqualTo(Code.PIX_KEY_NOT_FOUND);
        assertThat(registry.find("ana@nimbo.test")).contains(key);

        registry.remove(alice, key.keyId());
        assertThat(registry.find("ana@nimbo.test")).isEmpty();
        assertThat(registry.register(bob, PixKeyType.EMAIL, "ana@nimbo.test").type()).isEqualTo(PixKeyType.EMAIL);
    }

    @RepeatedTest(5)
    void concurrentRegistrationOfSameKeyHasOneWinner() throws Exception {
        List<UUID> owners = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            owners.add(UUID.randomUUID());
        }
        AtomicInteger accepted = new AtomicInteger();
        AtomicInteger refused = new AtomicInteger();

        runConcurrently(owners.stream().<Runnable>map(owner -> () -> {
            try {
                registry.register(owner, PixKeyType.EMAIL, "disputada@nimbo.test");
                accepted.incrementAndGet();
            } catch (PixException e) {
                assertThat(e.getCode()).isEqualTo(Code.PIX_KEY_ALREADY_REGISTERED);
                refused.incrementAndGet();
            }
        }).toList());

        assertThat(accepted).hasValue(1);
        assertThat(refused).hasValue(owners.size() - 1);
        assertThat(owners.stream().mapToInt(owner -> registry.keysOf(owner).size()).sum()).isEqualTo(1);
    }

    @RepeatedTest(5)
    void concurrentRegistrationNeverExceedsLimit() throws Exception {
        List<Runnable> tasks = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            String value = "chave" + i + "@nimbo.test";
            tasks.add(() -> {
                try {
                    registry.register(alice, PixKeyType.EMAIL, value);
                } catch (PixException e) {
                    assertThat(e.getCode()).isEqualTo(Code.PIX_KEY_LIMIT_REACHED);
                }
            });
            tasks.add(() -> {
                try {
                    registry.registerRandom(alice);
                } catch (PixException e) {
                    assertThat(e.getCode()).isEqualTo(Code.PIX_KEY_LIMIT_REACHED);
                }
            });
        }
        runConcurrently(tasks);

        assertThat(registry.keysOf(alice)).hasSize(PixKeyRegistry.MAX_KEYS_PER_ACCOUNT);
    }

    private static void runConcurrently(List<Runnable> tasks) throws InterruptedException {
        ExecutorService pool = Executors.newFixedThreadPool(16);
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
            assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
        } finally {
            pool.shutdownNow();
        }
        assertThat(failures).isEmpty();
    }
}
