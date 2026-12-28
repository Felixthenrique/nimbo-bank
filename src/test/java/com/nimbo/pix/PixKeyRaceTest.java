package com.nimbo.pix;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.nimbo.account.Account;
import com.nimbo.account.AccountService;
import com.nimbo.account.Transaction;
import com.nimbo.pix.PixController.PixRecipient;
import com.nimbo.pix.PixController.PixTransferRequest;
import com.nimbo.security.MovementIntent.Kind;
import com.nimbo.security.PinService;
import com.nimbo.security.SecurityController;
import com.nimbo.security.SecurityController.Operation;
import com.nimbo.security.SecurityController.PinAuthorizationRequest;
import com.nimbo.security.TestAuth;

// A chave troca de dono sem parar enquanto Pix são confirmados: cada centavo precisa chegar
// exatamente ao titular mostrado na consulta que gerou o keyId.
@SpringBootTest
class PixKeyRaceTest {

    @Autowired
    PixController pix;

    @Autowired
    PixKeyRegistry registry;

    @Autowired
    AccountService accountService;

    @Autowired
    SecurityController security;

    @Autowired
    PinService pins;

    @Test
    void concurrentRemovalNeverSendsMoneyToAnotherHolder() throws Exception {
        // Contas gravadas no banco; o saldo inicial entra por um crédito, como no app.
        Account payer = accountService.open("Pagador Teste");
        Account bruna = accountService.open("Bruna Teste");
        Account caio = accountService.open("Caio Teste");
        accountService.deposit(payer.getAccountId(), 1_000_000);
        pins.register(payer.getAccountId(), TestAuth.PIN.toCharArray(), TestAuth.PIN.toCharArray());
        String email = "corrida." + UUID.randomUUID().toString().substring(0, 8) + "@nimbo.test";
        registry.register(bruna.getAccountId(), PixKeyType.EMAIL, email);

        AtomicBoolean running = new AtomicBoolean(true);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(9);

        // Remove e recadastra a chave alternando o dono entre Bruna e Caio.
        Future<Integer> swapper = pool.submit(() -> {
            start.await();
            int swaps = 0;
            Account owner = bruna;
            while (running.get()) {
                for (PixKey key : registry.keysOf(owner.getAccountId())) {
                    registry.remove(owner.getAccountId(), key.keyId());
                }
                owner = owner == bruna ? caio : bruna;
                registry.register(owner.getAccountId(), PixKeyType.EMAIL, email);
                swaps++;
            }
            return swaps;
        });

        Map<String, AtomicInteger> confirmedCents = new ConcurrentHashMap<>();
        AtomicInteger changed = new AtomicInteger();
        List<Future<?>> payers = new ArrayList<>();
        for (int t = 0; t < 8; t++) {
            payers.add(pool.submit(() -> {
                start.await();
                for (int i = 0; i < 300; i++) {
                    PixRecipient recipient;
                    try {
                        recipient = pix.lookup(payer.getAccountId(), email, null);
                    } catch (PixException gone) {
                        continue; // Chave no intervalo entre remoção e recadastro.
                    }
                    try {
                        // Cada Pix pede sua própria autorização com o PIN de teste, como o app.
                        String token = security.authorizeWithPin(payer.getAccountId(), new PinAuthorizationRequest(
                                TestAuth.PIN.toCharArray(), new Operation(Kind.PIX, 1, null, email, null,
                                        recipient.keyId(), null))).token();
                        Transaction tx = pix.transfer(payer.getAccountId(), token, UUID.randomUUID().toString(), new PixTransferRequest(
                                email, null, recipient.keyId(), 1, null));
                        assertThat(tx.counterpartyName()).isEqualTo(recipient.holderName());
                        confirmedCents.computeIfAbsent(recipient.holderName(), name -> new AtomicInteger())
                                .incrementAndGet();
                    } catch (PixException e) {
                        assertThat(e.getCode()).isEqualTo(PixException.Code.PIX_KEY_CHANGED);
                        changed.incrementAndGet();
                    }
                }
                return null;
            }));
        }

        start.countDown();
        try {
            for (Future<?> payerTask : payers) {
                payerTask.get(60, TimeUnit.SECONDS);
            }
            running.set(false);
            assertThat(swapper.get(10, TimeUnit.SECONDS)).isPositive();
        } finally {
            // Encerra as threads mesmo se alguma verificação falhar.
            running.set(false);
            pool.shutdownNow();
        }

        int toBruna = sent(confirmedCents, bruna);
        int toCaio = sent(confirmedCents, caio);
        assertThat(accountService.balance(bruna.getAccountId())).contains(toBruna);
        assertThat(accountService.balance(caio.getAccountId())).contains(toCaio);
        assertThat(accountService.balance(payer.getAccountId())).contains(1_000_000 - toBruna - toCaio);
        // Recusas não deixam rastro: o extrato de quem paga tem só o crédito inicial e os Pix aceitos.
        assertThat(accountService.statement(payer.getAccountId()).transactions()).hasSize(1 + toBruna + toCaio);
        assertThat(accountService.statement(bruna.getAccountId()).transactions()).hasSize(toBruna);
        assertThat(accountService.statement(caio.getAccountId()).transactions()).hasSize(toCaio);
    }

    private static int sent(Map<String, AtomicInteger> confirmed, Account holder) {
        AtomicInteger cents = confirmed.get(holder.getHolderName());
        return cents == null ? 0 : cents.get();
    }
}
