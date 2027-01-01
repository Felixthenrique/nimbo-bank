package com.nimbo.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.nimbo.auth.TestUsers;
import com.nimbo.security.MovementAuthorizations;
import com.nimbo.security.TestAuth;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

@SpringBootTest
class MovementIdempotencyTest {
    @Autowired WebApplicationContext context;
    MockMvc mvc;

    @BeforeEach
    void setup() throws Exception {
        mvc = TestUsers.routedMvc(context);
    }

    private ResultActions movement(String path, String body, String key, String token)
            throws Exception {
        var request =
                post(path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
                        .header(MovementIdempotency.HEADER, key);
        if (token != null) request.header(MovementAuthorizations.HEADER, token);
        return mvc.perform(request);
    }

    private String credit(UUID account, int cents, String key) throws Exception {
        return movement(
                        "/accounts/" + account + "/deposits",
                        "{\"amountCents\":" + cents + "}",
                        key,
                        null)
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
    }

    private void balance(UUID account, int cents, int entries) throws Exception {
        mvc.perform(get("/accounts/" + account + "/statement"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balanceCents").value(cents))
                .andExpect(jsonPath("$.transactions.length()").value(entries));
    }

    @Test
    void sameDepositReturnsOriginalReceiptAndNewKeyIsNewMovement() throws Exception {
        UUID account = TestUsers.register(mvc).accountId();
        String key = UUID.randomUUID().toString();
        String original = credit(account, 500, key);
        assertThat(credit(account, 500, key)).isEqualTo(original);
        balance(account, 500, 1);
        movement("/accounts/" + account + "/deposits", "{\"amountCents\":501}", key, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
        credit(account, 500, UUID.randomUUID().toString());
        assertThat(credit(account, 500, key))
                .isEqualTo(original); // Original balance and timestamp.
        balance(account, 1000, 2);
    }

    @Test
    void concurrentDepositsOnlyExecuteOnce() throws Exception {
        UUID account = TestUsers.register(mvc).accountId();
        String key = UUID.randomUUID().toString();
        var pool = Executors.newFixedThreadPool(12);
        var start = new CountDownLatch(1);
        var calls = new ArrayList<Future<String>>();
        try {
            for (int i = 0; i < 12; i++)
                calls.add(
                        pool.submit(
                                () -> {
                                    start.await();
                                    return credit(account, 150, key);
                                }));
            start.countDown();
            String first = calls.getFirst().get(30, TimeUnit.SECONDS);
            for (var call : calls) assertThat(call.get(30, TimeUnit.SECONDS)).isEqualTo(first);
        } finally {
            pool.shutdownNow();
        }
        balance(account, 150, 1);
    }

    @Test
    void retryOfTransferWithNewConfirmationDoesNotDebitAgain() throws Exception {
        UUID source = TestUsers.register(mvc).accountId();
        UUID target = TestUsers.register(mvc).accountId();
        credit(source, 1000, UUID.randomUUID().toString());
        String body =
                "{\"fromAccountId\":\""
                        + source
                        + "\",\"toAccountId\":\""
                        + target
                        + "\",\"amountCents\":400}";
        String operation = TestAuth.transfer(target, 400);
        String key = UUID.randomUUID().toString();
        String token = TestAuth.token(mvc, source, operation);
        String original =
                movement("/transfers", body, key, token)
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        String fresh = TestAuth.token(mvc, source, operation);
        assertThat(
                        movement("/transfers", body, key, fresh)
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString())
                .isEqualTo(original);
        // The same response remains recoverable after the authorization token is consumed.
        assertThat(
                        movement("/transfers", body, key, token)
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString())
                .isEqualTo(original);
        movement("/transfers", body, UUID.randomUUID().toString(), token)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTHORIZATION_ALREADY_USED"));
        balance(source, 600, 2);
        balance(target, 400, 1);
    }

    @Test
    void rejectedMovementCanRetryWithSameKeyAfterCorrectionOfBalance() throws Exception {
        UUID account = TestUsers.register(mvc).accountId();
        String path = "/accounts/" + account + "/withdrawals";
        String key = UUID.randomUUID().toString();
        String operation = TestAuth.withdrawal(100);
        movement(path, "{\"amountCents\":100}", key, TestAuth.token(mvc, account, operation))
                .andExpect(status().isUnprocessableEntity());
        balance(account, 0, 0);
        credit(account, 200, UUID.randomUUID().toString());
        String body = "{\"amountCents\":100}";
        String result =
                movement(path, body, key, TestAuth.token(mvc, account, operation))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        assertThat(
                        movement(path, body, key, null)
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString())
                .isEqualTo(result);
        balance(account, 100, 2);
    }

    @Test
    void keyIsScopedToAccountAndMissingKeyCannotMoveBalance() throws Exception {
        UUID first = TestUsers.register(mvc).accountId();
        UUID second = TestUsers.register(mvc).accountId();
        String key = UUID.randomUUID().toString();
        credit(first, 200, key);
        credit(second, 300, key);
        MockMvc explicit =
                MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        TestUsers.Owner owner = TestUsers.ownerOf(first);
        explicit.perform(
                        post("/accounts/" + first + "/deposits")
                                .session(owner.session())
                                .header(owner.csrfHeader(), owner.csrfToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"amountCents\":100}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REQUIRED"));
        balance(first, 200, 1);
        balance(second, 300, 1);
    }

    @Test
    void pixRetryAfterKeyRemovalReturnsTheOriginalReceipt() throws Exception {
        UUID payer = TestUsers.register(mvc).accountId();
        UUID receiver = TestUsers.register(mvc).accountId();
        credit(payer, 1000, UUID.randomUUID().toString());
        String email = TestUsers.freshEmail("pix");
        String registered =
                mvc.perform(
                                post("/accounts/" + receiver + "/pix-keys")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"key\":\"" + email + "\"}"))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        String keyId = com.jayway.jsonpath.JsonPath.read(registered, "$.keyId");
        String path = "/accounts/" + payer + "/pix/transfers";
        String body = "{\"key\":\"" + email + "\",\"keyId\":\"" + keyId + "\",\"amountCents\":200}";
        String key = UUID.randomUUID().toString();
        String token = TestAuth.token(mvc, payer, TestAuth.pix(email, "EMAIL", keyId, 200, null));
        String first =
                movement(path, body, key, token)
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        mvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(
                                "/accounts/" + receiver + "/pix-keys/" + keyId))
                .andExpect(status().isNoContent());
        assertThat(
                        movement(path, body, key, token)
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString())
                .isEqualTo(first);
        balance(payer, 800, 2);
        balance(receiver, 200, 1);
    }

    @Test
    void statusIsReadOnlyAccountScopedAndReturnsOriginalReceipt() throws Exception {
        UUID owner = TestUsers.register(mvc).accountId();
        UUID other = TestUsers.register(mvc).accountId();
        String key = UUID.randomUUID().toString();
        String statusPath = "/accounts/" + owner + "/movements/" + key;
        mvc.perform(get(statusPath))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UNCONFIRMED"))
                .andExpect(jsonPath("$.receipt").isEmpty());
        String original = credit(owner, 400, key);
        String txId = com.jayway.jsonpath.JsonPath.read(original, "$.transactionId");
        for (int i = 0; i < 3; i++) {
            mvc.perform(get(statusPath))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("COMPLETED"))
                    .andExpect(jsonPath("$.receipt.transactionId").value(txId))
                    .andExpect(jsonPath("$.receipt.amountCents").value(400));
        }
        mvc.perform(get("/accounts/" + other + "/movements/" + key))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UNCONFIRMED"));
        MockMvc explicit =
                MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        explicit.perform(get(statusPath).with(TestUsers.ownerOf(other).auth()))
                .andExpect(status().isForbidden());
        explicit.perform(get(statusPath)).andExpect(status().isUnauthorized());
        balance(owner, 400, 1);
        balance(other, 0, 0);
    }
}
