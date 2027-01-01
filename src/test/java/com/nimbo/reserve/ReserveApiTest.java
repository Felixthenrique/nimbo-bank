package com.nimbo.reserve;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbo.account.AccountService;
import com.nimbo.auth.TestUsers;

import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;
import java.util.concurrent.*;

@SpringBootTest
class ReserveApiTest {
    private static final String PIN = "135790";
    @Autowired WebApplicationContext context;
    @Autowired ObjectMapper json;
    @Autowired AccountService accounts;
    MockMvc mvc;
    TestUsers.Owner owner;
    String root;

    @BeforeEach
    void setup() throws Exception {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        owner = TestUsers.register(mvc);
        root = "/accounts/" + owner.accountId();
        pin();
        accounts.deposit(owner.accountId(), 10000);
    }

    @Test
    void savesAndRedeemsExactlyOnceWithLedgerReceiptsAndNoMoneyCreation() throws Exception {
        assertBalances(10000, 0);
        String key = UUID.randomUUID().toString();
        String token = authorize("RESERVE_SAVE", 4500);
        JsonNode save = success("saves", 4500, key, token);
        assertThat(save.path("type").asText()).isEqualTo("RESERVE_SAVE");
        assertThat(save.path("balanceAfterCents").asInt()).isEqualTo(5500);
        assertThat(success("saves", 4500, key, null)).isEqualTo(save);
        mvc.perform(move("redemptions", 4500, key, null)).andExpect(status().isConflict());
        assertBalances(5500, 4500);
        JsonNode redeem =
                success(
                        "redemptions",
                        2000,
                        UUID.randomUUID().toString(),
                        authorize("RESERVE_REDEEM", 2000));
        assertThat(redeem.path("type").asText()).isEqualTo("RESERVE_REDEEM");
        assertBalances(7500, 2500);
        mvc.perform(get(root + "/movements/" + key).with(owner.auth()))
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$.receipt.transactionId")
                                .value(save.path("transactionId").asText()));
        mvc.perform(get(root + "/statement/page").param("q", "nimbo reserva").with(owner.auth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.transactions.length()").value(2));
    }

    @Test
    void rejectsInvalidAmountsWrongTokenAndOtherAccountsWithoutChangingBalances() throws Exception {
        TestUsers.Owner other = TestUsers.register(mvc);
        mvc.perform(get(root + "/reserve").with(other.auth())).andExpect(status().isForbidden());
        mvc.perform(move("saves", 100, UUID.randomUUID().toString(), null).with(other.auth()))
                .andExpect(status().isForbidden());
        mvc.perform(get(root + "/reserve")).andExpect(status().isUnauthorized());
        for (String body :
                new String[] {
                    "{}",
                    "{\"amountCents\":0}",
                    "{\"amountCents\":-1}",
                    "{\"amountCents\":1.2}",
                    "{\"amountCents\":\"100\"}"
                }) {
            mvc.perform(
                            post(root + "/reserve/saves")
                                    .with(owner.auth())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .header("Idempotency-Key", UUID.randomUUID().toString())
                                    .content(body))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(move("saves", 100, UUID.randomUUID().toString(), null))
                .andExpect(status().isUnauthorized());
        mvc.perform(
                        move(
                                "redemptions",
                                100,
                                UUID.randomUUID().toString(),
                                authorize("RESERVE_SAVE", 100)))
                .andExpect(status().isForbidden());
        mvc.perform(
                        move(
                                "saves",
                                200,
                                UUID.randomUUID().toString(),
                                authorize("RESERVE_SAVE", 100)))
                .andExpect(status().isForbidden());
        mvc.perform(
                        move(
                                "saves",
                                10001,
                                UUID.randomUUID().toString(),
                                authorize("RESERVE_SAVE", 10001)))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(
                        move(
                                "redemptions",
                                1,
                                UUID.randomUUID().toString(),
                                authorize("RESERVE_REDEEM", 1)))
                .andExpect(status().isUnprocessableEntity());
        assertBalances(10000, 0);
    }

    @Test
    void concurrentSavesCannotSpendTheSameBalance() throws Exception {
        String a = authorize("RESERVE_SAVE", 8000), b = authorize("RESERVE_SAVE", 8000);
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Callable<Integer> first =
                    () -> {
                        start.await();
                        return mvc.perform(move("saves", 8000, UUID.randomUUID().toString(), a))
                                .andReturn()
                                .getResponse()
                                .getStatus();
                    };
            Callable<Integer> second =
                    () -> {
                        start.await();
                        return mvc.perform(move("saves", 8000, UUID.randomUUID().toString(), b))
                                .andReturn()
                                .getResponse()
                                .getStatus();
                    };
            Future<Integer> fa = pool.submit(first), fb = pool.submit(second);
            start.countDown();
            assertThat(
                            java.util.List.of(
                                    fa.get(10, TimeUnit.SECONDS), fb.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 422);
        }
        assertBalances(2000, 8000);
    }

    @Test
    void redeemCannotOverflowAvailableBalance() throws Exception {
        success("saves", 5000, UUID.randomUUID().toString(), authorize("RESERVE_SAVE", 5000));
        accounts.deposit(owner.accountId(), Integer.MAX_VALUE - 5000);
        mvc.perform(
                        move(
                                "redemptions",
                                1,
                                UUID.randomUUID().toString(),
                                authorize("RESERVE_REDEEM", 1)))
                .andExpect(status().isUnprocessableEntity());
        assertBalances(Integer.MAX_VALUE, 5000);
    }

    @Test
    void rejectsMissingCsrfAndConfirmationFromDifferentSession() throws Exception {
        String token = authorize("RESERVE_SAVE", 100);
        mvc.perform(
                        post(root + "/reserve/saves")
                                .session(owner.session())
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .header("X-Nimbo-Authorization", token)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"amountCents\":100}"))
                .andExpect(status().isForbidden());
        assertBalances(10000, 0);
        TestUsers.Owner anotherSession = TestUsers.login(mvc, owner.email(), TestUsers.PASSWORD);
        mvc.perform(
                        post(root + "/reserve/saves")
                                .with(anotherSession.auth())
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .header("X-Nimbo-Authorization", token)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"amountCents\":100}"))
                .andExpect(status().isForbidden());
        assertBalances(10000, 0);
        success("saves", 100, UUID.randomUUID().toString(), authorize("RESERVE_SAVE", 100));
        assertBalances(9900, 100);
    }

    @Test
    void reserveAndWithdrawalCannotSpendTheSameFundsAndDoNotChangeCredit() throws Exception {
        JsonNode original =
                read(
                        mvc.perform(get(root + "/credit").with(owner.auth()))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString());
        String reserve = authorize("RESERVE_SAVE", 8000), withdraw = authorize("WITHDRAWAL", 8000);
        CountDownLatch start = new CountDownLatch(1);
        int saved;
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            var first =
                    pool.submit(
                            () -> {
                                start.await();
                                return mvc.perform(
                                                move(
                                                        "saves",
                                                        8000,
                                                        UUID.randomUUID().toString(),
                                                        reserve))
                                        .andReturn()
                                        .getResponse()
                                        .getStatus();
                            });
            var second =
                    pool.submit(
                            () -> {
                                start.await();
                                return mvc.perform(
                                                post(root + "/withdrawals")
                                                        .with(owner.auth())
                                                        .header(
                                                                "Idempotency-Key",
                                                                UUID.randomUUID().toString())
                                                        .header("X-Nimbo-Authorization", withdraw)
                                                        .contentType(MediaType.APPLICATION_JSON)
                                                        .content("{\"amountCents\":8000}"))
                                        .andReturn()
                                        .getResponse()
                                        .getStatus();
                            });
            start.countDown();
            saved = first.get(10, TimeUnit.SECONDS);
            assertThat(java.util.List.of(saved, second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 422);
        }
        assertBalances(2000, saved == 200 ? 8000 : 0);
        JsonNode after =
                read(
                        mvc.perform(get(root + "/credit").with(owner.auth()))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString());
        assertThat(after).isEqualTo(original);
    }

    private void pin() throws Exception {
        mvc.perform(
                        post(root + "/security/pin")
                                .with(owner.auth())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        json.createObjectNode()
                                                .put("pin", PIN)
                                                .put("pinConfirmation", PIN)
                                                .toString()))
                .andExpect(status().isCreated());
    }

    private String authorize(String type, int cents) throws Exception {
        var body = json.createObjectNode().put("pin", PIN);
        body.putObject("operation").put("type", type).put("amountCents", cents);
        return read(mvc.perform(
                                post(root + "/security/authorizations")
                                        .with(owner.auth())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(body.toString()))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .path("token")
                .asText();
    }

    private MockHttpServletRequestBuilder move(String route, int amount, String key, String token) {
        var request =
                post(root + "/reserve/" + route)
                        .with(owner.auth())
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.createObjectNode().put("amountCents", amount).toString());
        if (token != null) request.header("X-Nimbo-Authorization", token);
        return request;
    }

    private JsonNode success(String route, int amount, String key, String token) throws Exception {
        return read(
                mvc.perform(move(route, amount, key, token))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString());
    }

    private JsonNode read(String value) throws Exception {
        return json.readTree(value);
    }

    private void assertBalances(int available, int reserved) throws Exception {
        mvc.perform(get(root + "/reserve").with(owner.auth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableCents").value(available))
                .andExpect(jsonPath("$.reservedCents").value(reserved));
    }
}
