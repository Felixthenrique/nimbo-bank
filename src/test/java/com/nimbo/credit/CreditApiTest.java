package com.nimbo.credit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbo.auth.TestUsers;
import com.nimbo.auth.TestUsers.Owner;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;
import java.util.concurrent.*;

@SpringBootTest
@Import(CreditApiTest.TestClockConfig.class)
class CreditApiTest {
    static final String PIN = "135790";
    static final String AUTH = "X-Nimbo-Authorization";
    static final String KEY = "Idempotency-Key";
    @Autowired WebApplicationContext context;
    @Autowired ObjectMapper json;
    @Autowired TestClock clock;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    MockMvc mvc;
    Owner owner;
    String base;

    @TestConfiguration
    static class TestClockConfig {
        @Bean
        @Primary
        TestClock creditClock() {
            return new TestClock();
        }
    }

    static class TestClock extends Clock {
        private Instant time = Instant.parse("2026-12-10T16:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(time, zone);
        }

        @Override
        public Instant instant() {
            return time;
        }

        void advance(long days) {
            time = time.plus(Duration.ofDays(days));
        }

        void advanceSeconds(long seconds) {
            time = time.plusSeconds(seconds);
        }

        void reset() {
            time = Instant.parse("2026-12-10T16:00:00Z");
        }
    }

    @BeforeEach
    void setup() throws Exception {
        clock.reset();
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        owner = TestUsers.register(mvc);
        base = "/accounts/" + owner.accountId() + "/credit";
        mvc.perform(
                        post("/accounts/" + owner.accountId() + "/security/pin")
                                .with(owner.auth())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(payload("pin", PIN, "pinConfirmation", PIN)))
                .andExpect(status().isCreated());
        fund(300_000);
    }

    @Test
    void recentPurchaseTokensAreSingleUseAndBindTheExactCatalogPurchase() throws Exception {
        issue();
        JsonNode item = getJson(base + "/card/catalog");
        String catalogId = item.path("catalogId").asText();
        String merchant = item.path("merchant").asText();
        int amount = item.path("amountCents").asInt();
        String operation =
                payload(
                        "type",
                        "CARD_PURCHASE",
                        "amountCents",
                        amount,
                        "description",
                        merchant,
                        "installments",
                        1,
                        "toAccountId",
                        catalogId);
        auth(operation);
        String recentPath = "/accounts/" + owner.accountId() + "/security/purchase-authorizations";
        String envelope = payload("operation", json.readTree(operation));
        String recentToken =
                json.readTree(
                                mvc.perform(
                                                post(recentPath)
                                                        .with(owner.auth())
                                                        .contentType(MediaType.APPLICATION_JSON)
                                                        .content(envelope))
                                        .andExpect(status().isCreated())
                                        .andReturn()
                                        .getResponse()
                                        .getContentAsString())
                        .path("token")
                        .asText();
        String body =
                payload(
                        "amountCents",
                        amount,
                        "merchant",
                        merchant,
                        "installments",
                        1,
                        "catalogId",
                        catalogId);
        ok(base + "/card/purchases", body, UUID.randomUUID().toString(), recentToken);
        mvc.perform(
                        request(
                                base + "/card/purchases",
                                body,
                                UUID.randomUUID().toString(),
                                recentToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTHORIZATION_ALREADY_USED"));
        assertThat(getJson(base + "/card").path("usedLimitCents").asInt()).isEqualTo(amount);
        Owner other = TestUsers.register(mvc);
        mvc.perform(
                        post(recentPath)
                                .with(other.auth())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(envelope))
                .andExpect(status().isForbidden());
    }

    @Test
    void profileIsStableEvenAfterManualTestDepositAndLoan() throws Exception {
        JsonNode before = getJson(base);
        assertThat(before.path("score").asInt()).isEqualTo(600);
        assertThat(before.path("simulatedIncomeCents").asInt()).isEqualTo(150_000);
        assertThat(before.path("starterLimitCents").asInt()).isEqualTo(20_000);
        fund(100_000);
        assertThat(getJson(base)).isEqualTo(before);
        JsonNode quote = quote(50_000, 12);
        assertThat(quote.path("installmentCents").asInt())
                .isEqualTo(CreditPolicy.installment(50_000, 12, 300));
        String id = quote.path("quoteId").asText();
        String token =
                auth(payload("type", "LOAN_CONTRACT", "toAccountId", id, "amountCents", 50000));
        String key = UUID.randomUUID().toString();
        String body = payload("quoteId", id, "principalCents", 50000);
        JsonNode loan = ok(base + "/loans", body, key, token);
        assertThat(loan.path("installments").size()).isEqualTo(12);
        assertThat(ok(base + "/loans", body, key, null)).isEqualTo(loan);
        assertThat(getJson(base + "/loans").size()).isEqualTo(1);
        JsonNode after = getJson(base);
        assertThat(after.path("referenceBalanceCents"))
                .isEqualTo(before.path("referenceBalanceCents"));
        assertThat(after.path("simulatedIncomeCents"))
                .isEqualTo(before.path("simulatedIncomeCents"));
        assertThat(after.path("outstandingDebtCents").asLong())
                .isEqualTo(quote.path("totalCents").asLong());
        assertThat(after.path("installmentBudgetCents").asInt())
                .isLessThan(before.path("installmentBudgetCents").asInt());
        assertThat(
                        getJson("/accounts/" + owner.accountId() + "/statement")
                                .path("transactions")
                                .toString())
                .contains("LOAN_DISBURSEMENT");
        int amount = loan.path("installmentCents").asInt();
        String loanId = loan.path("loanId").asText();
        String repay =
                auth(
                        payload(
                                "type",
                                "LOAN_REPAYMENT",
                                "amountCents",
                                amount,
                                "toAccountId",
                                loanId,
                                "installments",
                                1));
        String uri = base + "/loans/" + loanId + "/installments/1/payments";
        String payKey = UUID.randomUUID().toString();
        String payBody = payload("amountCents", amount);
        JsonNode payment = ok(uri, payBody, payKey, repay);
        assertThat(ok(uri, payBody, payKey, null)).isEqualTo(payment);
        assertThat(
                        getJson(base + "/loans")
                                .get(0)
                                .path("installments")
                                .get(0)
                                .path("status")
                                .asText())
                .isEqualTo("PAID");
        assertThat(
                        getJson("/accounts/" + owner.accountId() + "/statement")
                                .path("transactions")
                                .toString())
                .contains("LOAN_REPAYMENT");
    }

    @Test
    void cardDetailsRequireBoundTokenAndPaymentsReleaseLimit() throws Exception {
        issue();
        String number = getJson(base + "/card").path("maskedNumber").asText();
        assertThat(number).contains("NIMBO");
        mvc.perform(post(base + "/card/details").with(owner.auth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessRemainingSeconds").value(300));
        String details = auth(payload("type", "CARD_DETAILS"));
        JsonNode full = ok(base + "/card/details", "{}", null, details);
        assertThat(full.path("simulated").asBoolean()).isTrue();
        assertThat(full.path("cardNumber").asText()).startsWith("NIMBO-DEMO-");
        assertThat(full.path("cvv").asText()).isEqualTo("SIM");
        mvc.perform(post(base + "/card/details").with(owner.auth()).header(AUTH, details))
                .andExpect(status().isForbidden());
        String key = UUID.randomUUID().toString();
        String buy =
                auth(
                        payload(
                                "type",
                                "CARD_PURCHASE",
                                "amountCents",
                                9999,
                                "description",
                                "Loja",
                                "installments",
                                3));
        String body = payload("amountCents", 9999, "merchant", "Loja", "installments", 3);
        JsonNode purchase = ok(base + "/card/purchases", body, key, buy);
        assertThat(ok(base + "/card/purchases", body, key, null)).isEqualTo(purchase);
        assertThat(getJson(base + "/card").path("availableLimitCents").asInt()).isEqualTo(10_001);
        JsonNode invoices = getJson(base + "/card/invoices");
        assertThat(invoices.size()).isEqualTo(3);
        assertThat(invoices.get(0).path("month").asText()).isEqualTo("2027-01");
        assertThat(invoices.get(0).path("totalCents").asInt()).isEqualTo(3333);
        String pay =
                auth(
                        payload(
                                "type",
                                "CARD_PAYMENT",
                                "amountCents",
                                1000,
                                "description",
                                "2027-01"));
        JsonNode result =
                ok(
                        base + "/card/invoices/2027-01/payments",
                        payload("amountCents", 1000),
                        UUID.randomUUID().toString(),
                        pay);
        assertThat(result.path("transaction").path("type").asText()).isEqualTo("CARD_PAYMENT");
        assertThat(getJson(base + "/card").path("availableLimitCents").asInt()).isEqualTo(11_001);
        assertThat(getJson(base + "/card/invoices").get(0).path("remainingCents").asInt())
                .isEqualTo(2333);
        clock.advance(30);
        assertThat(getJson(base + "/card").path("blocked").asBoolean()).isTrue();
        assertThat(getJson(base).path("installmentBudgetCents").asInt()).isZero();
        assertThat(getJson(base).path("score").asInt()).isLessThan(600);
    }

    @Test
    void bulkReadsKeepQueryCountConstantAsInvoicesAndLoansGrow() throws Exception {
        issue();
        // Use real persisted data and the actual JDBC queries, not an in-memory database.
        String purchaseToken =
                auth(
                        payload(
                                "type",
                                "CARD_PURCHASE",
                                "amountCents",
                                12000,
                                "description",
                                "Store",
                                "installments",
                                12));
        ok(
                base + "/card/purchases",
                payload("amountCents", 12000, "merchant", "Store", "installments", 12),
                UUID.randomUUID().toString(),
                purchaseToken);
        for (int i = 0; i < 2; i++) {
            JsonNode quote = quote(10_000, 3);
            String id = quote.path("quoteId").asText();
            String token =
                    auth(payload("type", "LOAN_CONTRACT", "toAccountId", id, "amountCents", 10000));
            ok(
                    base + "/loans",
                    payload("quoteId", id, "principalCents", 10000),
                    UUID.randomUUID().toString(),
                    token);
        }
        org.springframework.jdbc.core.JdbcTemplate counted = org.mockito.Mockito.spy(jdbc);
        com.nimbo.account.AccountService accountService =
                org.mockito.Mockito.mock(com.nimbo.account.AccountService.class);
        org.mockito.Mockito.when(accountService.openingBalanceCents(owner.accountId()))
                .thenReturn(50_000);
        CreditService service =
                new CreditService(
                        accountService, new CreditStore(counted), null, json, clock, null);

        org.mockito.Mockito.clearInvocations(counted);
        var invoices = service.invoices(owner.accountId());
        assertThat(invoices).hasSize(12);
        assertThat(invoices)
                .allSatisfy(
                        invoice -> {
                            assertThat(invoice.purchases()).hasSize(1);
                            assertThat(invoice.totalCents()).isEqualTo(1000);
                        });
        assertThat(json.readTree(json.writeValueAsString(invoices)))
                .isEqualTo(getJson(base + "/card/invoices"));
        assertThat(countCreditSelects(counted)).isEqualTo(2);

        org.mockito.Mockito.clearInvocations(counted);
        var loans = service.loans(owner.accountId());
        assertThat(loans).hasSize(2);
        assertThat(loans).allSatisfy(loan -> assertThat(loan.installments()).hasSize(3));
        assertThat(json.readTree(json.writeValueAsString(loans)))
                .isEqualTo(getJson(base + "/loans"));
        assertThat(countCreditSelects(counted)).isEqualTo(2);

        org.mockito.Mockito.clearInvocations(counted);
        var profile = service.profile(owner.accountId());
        assertThat(json.readTree(json.writeValueAsString(profile))).isEqualTo(getJson(base));
        assertThat(countCreditSelects(counted)).isEqualTo(2);
    }

    private static long countCreditSelects(org.springframework.jdbc.core.JdbcTemplate counted) {
        return org.mockito.Mockito.mockingDetails(counted).getInvocations().stream()
                .filter(
                        call ->
                                call.getMethod().getName().equals("query")
                                        && call.getMethod().getParameterCount() == 3
                                        && call.getMethod().getParameterTypes()[0] == String.class
                                        && call.getMethod().getParameterTypes()[2]
                                                == Object[].class)
                .count();
    }

    @Test
    void rejectsCrossAccountRequestsAndMismatchedAuthorization() throws Exception {
        Owner other = TestUsers.register(mvc);
        mvc.perform(get(base + "/card").with(other.auth())).andExpect(status().isForbidden());
        mvc.perform(post(base + "/card").with(other.auth()).header(KEY, UUID.randomUUID()))
                .andExpect(status().isForbidden());
        issue();
        String bad =
                auth(
                        payload(
                                "type",
                                "CARD_PURCHASE",
                                "amountCents",
                                1000,
                                "description",
                                "A",
                                "installments",
                                1));
        mvc.perform(
                        request(
                                base + "/card/purchases",
                                payload("amountCents", 1001, "merchant", "A", "installments", 1),
                                UUID.randomUUID().toString(),
                                bad))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTHORIZATION_MISMATCH"));
        assertThat(getJson(base + "/card").path("usedLimitCents").asInt()).isZero();
        mvc.perform(
                        request(
                                base + "/loans/quote",
                                payload("principalCents", 1000000, "months", 3),
                                UUID.randomUUID().toString(),
                                null))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void quoteExpiresAndCannotBeReusedForNewCredit() throws Exception {
        JsonNode quote = quote(10_000, 3);
        String id = quote.path("quoteId").asText();
        clock.advance(1);
        String token =
                auth(payload("type", "LOAN_CONTRACT", "amountCents", 10000, "toAccountId", id));
        mvc.perform(
                        request(
                                base + "/loans",
                                payload("quoteId", id, "principalCents", 10000),
                                UUID.randomUUID().toString(),
                                token))
                .andExpect(status().isConflict());
        assertThat(getJson(base + "/loans").size()).isZero();
    }

    @Test
    void concurrentCardPurchasesCannotOverspend() throws Exception {
        issue();
        String intent =
                payload(
                        "type",
                        "CARD_PURCHASE",
                        "amountCents",
                        15000,
                        "description",
                        "Loja",
                        "installments",
                        1);
        String a = auth(intent),
                b = auth(intent),
                body = payload("amountCents", 15000, "merchant", "Loja", "installments", 1);
        try (ExecutorService threads = Executors.newFixedThreadPool(2)) {
            CountDownLatch latch = new CountDownLatch(1);
            Callable<Integer> first =
                    () -> {
                        latch.await();
                        return mvc.perform(
                                        request(
                                                base + "/card/purchases",
                                                body,
                                                UUID.randomUUID().toString(),
                                                a))
                                .andReturn()
                                .getResponse()
                                .getStatus();
                    };
            Callable<Integer> second =
                    () -> {
                        latch.await();
                        return mvc.perform(
                                        request(
                                                base + "/card/purchases",
                                                body,
                                                UUID.randomUUID().toString(),
                                                b))
                                .andReturn()
                                .getResponse()
                                .getStatus();
                    };
            Future<Integer> fa = threads.submit(first), fb = threads.submit(second);
            latch.countDown();
            assertThat(
                            java.util.List.of(
                                    fa.get(10, TimeUnit.SECONDS), fb.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 422);
        }
        assertThat(getJson(base + "/card").path("usedLimitCents").asInt()).isEqualTo(15000);
    }

    @Test
    void manualLockIsIdempotentAndOnlyUnlocksVoluntaryBlock() throws Exception {
        issue();
        String lock = auth(payload("type", "CARD_LOCK"));
        String key = UUID.randomUUID().toString();
        String body = payload("locked", true);
        JsonNode card = ok(base + "/card/lock", body, key, lock);
        assertThat(card.path("locked").asBoolean()).isTrue();
        assertThat(card.path("blocked").asBoolean()).isTrue();
        assertThat(ok(base + "/card/lock", body, key, null)).isEqualTo(card);
        String buy =
                auth(
                        payload(
                                "type",
                                "CARD_PURCHASE",
                                "amountCents",
                                10,
                                "description",
                                "Teste",
                                "installments",
                                1));
        mvc.perform(
                        request(
                                base + "/card/purchases",
                                payload("amountCents", 10, "merchant", "Teste", "installments", 1),
                                UUID.randomUUID().toString(),
                                buy))
                .andExpect(status().isUnprocessableEntity());
        String unlock = auth(payload("type", "CARD_UNLOCK"));
        assertThat(
                        ok(
                                        base + "/card/lock",
                                        payload("locked", false),
                                        UUID.randomUUID().toString(),
                                        unlock)
                                .path("blocked")
                                .asBoolean())
                .isFalse();
    }

    @Test
    void twoQuotesCompetingForSameCreditCannotBothContract() throws Exception {
        JsonNode first = quote(50_000, 12), second = quote(50_000, 12);
        String firstId = first.path("quoteId").asText(), secondId = second.path("quoteId").asText();
        String a =
                auth(
                        payload(
                                "type",
                                "LOAN_CONTRACT",
                                "amountCents",
                                50000,
                                "toAccountId",
                                firstId));
        String b =
                auth(
                        payload(
                                "type",
                                "LOAN_CONTRACT",
                                "amountCents",
                                50000,
                                "toAccountId",
                                secondId));
        try (ExecutorService threads = Executors.newFixedThreadPool(2)) {
            CountDownLatch latch = new CountDownLatch(1);
            Callable<Integer> firstRun =
                    () -> {
                        latch.await();
                        return mvc.perform(
                                        request(
                                                base + "/loans",
                                                payload(
                                                        "quoteId",
                                                        firstId,
                                                        "principalCents",
                                                        50000),
                                                UUID.randomUUID().toString(),
                                                a))
                                .andReturn()
                                .getResponse()
                                .getStatus();
                    };
            Callable<Integer> secondRun =
                    () -> {
                        latch.await();
                        return mvc.perform(
                                        request(
                                                base + "/loans",
                                                payload(
                                                        "quoteId",
                                                        secondId,
                                                        "principalCents",
                                                        50000),
                                                UUID.randomUUID().toString(),
                                                b))
                                .andReturn()
                                .getResponse()
                                .getStatus();
                    };
            Future<Integer> fa = threads.submit(firstRun), fb = threads.submit(secondRun);
            latch.countDown();
            assertThat(
                            java.util.List.of(
                                    fa.get(10, TimeUnit.SECONDS), fb.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 422);
        }
        assertThat(getJson(base + "/loans").size()).isEqualTo(1);
        assertThat(getJson("/accounts/" + owner.accountId()).asInt()).isEqualTo(350_000);
    }

    @Test
    void foreignQuoteAndInvoiceOverpaymentAreRejectedWithoutMovement() throws Exception {
        issue();
        String buy =
                auth(
                        payload(
                                "type",
                                "CARD_PURCHASE",
                                "amountCents",
                                10000,
                                "description",
                                "Loja",
                                "installments",
                                3));
        ok(
                base + "/card/purchases",
                payload("amountCents", 10000, "merchant", "Loja", "installments", 3),
                UUID.randomUUID().toString(),
                buy);
        JsonNode invoices = getJson(base + "/card/invoices");
        assertThat(invoices.get(0).path("totalCents").asInt()).isEqualTo(3334);
        assertThat(invoices.get(1).path("totalCents").asInt()).isEqualTo(3333);
        assertThat(invoices.get(2).path("totalCents").asInt()).isEqualTo(3333);
        String pay =
                auth(
                        payload(
                                "type",
                                "CARD_PAYMENT",
                                "amountCents",
                                3335,
                                "description",
                                "2027-01"));
        mvc.perform(
                        request(
                                base + "/card/invoices/2027-01/payments",
                                payload("amountCents", 3335),
                                UUID.randomUUID().toString(),
                                pay))
                .andExpect(status().isUnprocessableEntity());
        assertThat(getJson("/accounts/" + owner.accountId()).asInt()).isEqualTo(300_000);
        JsonNode quote = quote(10000, 3);
        Owner other = TestUsers.register(mvc);
        String quoteId = quote.path("quoteId").asText();
        String otherPath = "/accounts/" + other.accountId();
        mvc.perform(
                        post(otherPath + "/security/pin")
                                .with(other.auth())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(payload("pin", PIN, "pinConfirmation", PIN)))
                .andExpect(status().isCreated());
        String authResponse =
                mvc.perform(
                                post(otherPath + "/security/authorizations")
                                        .with(other.auth())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                payload(
                                                        "pin",
                                                        PIN,
                                                        "operation",
                                                        json.readTree(
                                                                payload(
                                                                        "type",
                                                                        "LOAN_CONTRACT",
                                                                        "amountCents",
                                                                        10000,
                                                                        "toAccountId",
                                                                        quoteId)))))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        String otherToken = json.readTree(authResponse).path("token").asText();
        mvc.perform(
                        post(otherPath + "/credit/loans")
                                .with(other.auth())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(payload("quoteId", quoteId, "principalCents", 10000))
                                .header(KEY, UUID.randomUUID().toString())
                                .header(AUTH, otherToken))
                .andExpect(status().isNotFound());
        assertThat(getJson(base + "/loans").size()).isZero();
    }

    @Test
    void recentCardAccessExpiresWithoutSlidingAndNeverAuthorizesMoneyMovement() throws Exception {
        issue();
        assertThat(getJson(base + "/card/access").path("remainingSeconds").asInt()).isEqualTo(300);
        clock.advanceSeconds(60);
        mvc.perform(post(base + "/card/details").with(owner.auth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessRemainingSeconds").value(240));
        assertThat(getJson(base + "/card/access").path("remainingSeconds").asInt()).isEqualTo(240);
        String purchase = payload("amountCents", 2000, "merchant", "Loja", "installments", 1);
        mvc.perform(request(base + "/card/purchases", purchase, UUID.randomUUID().toString(), null))
                .andExpect(status().isUnauthorized());
        mvc.perform(
                        request(
                                base + "/card/lock",
                                payload("locked", true),
                                UUID.randomUUID().toString(),
                                null))
                .andExpect(status().isUnauthorized());
        String token =
                auth(
                        payload(
                                "type",
                                "CARD_PURCHASE",
                                "amountCents",
                                2000,
                                "description",
                                "Loja",
                                "installments",
                                1));
        ok(base + "/card/purchases", purchase, UUID.randomUUID().toString(), token);
        clock.advanceSeconds(240);
        assertThat(getJson(base + "/card/access").path("remainingSeconds").asInt()).isZero();
        mvc.perform(post(base + "/card/details").with(owner.auth()))
                .andExpect(status().isUnauthorized());
        String details = auth(payload("type", "CARD_DETAILS"));
        ok(base + "/card/details", "{}", null, details);
        assertThat(getJson(base + "/card/access").path("remainingSeconds").asInt()).isEqualTo(300);
    }

    @Test
    void recentCardAccessIsBoundToTheAccountAndLoginSession() throws Exception {
        issue();
        Owner sameAccountNewLogin = TestUsers.login(mvc, owner.email(), TestUsers.PASSWORD);
        mvc.perform(get(base + "/card/access").with(sameAccountNewLogin.auth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.remainingSeconds").value(0));
        mvc.perform(post(base + "/card/details").with(sameAccountNewLogin.auth()))
                .andExpect(status().isUnauthorized());
        Owner other = TestUsers.register(mvc);
        mvc.perform(get(base + "/card/access").with(other.auth()))
                .andExpect(status().isForbidden());
        mvc.perform(post(base + "/card/details").with(other.auth()))
                .andExpect(status().isForbidden());
        mvc.perform(post("/auth/logout").with(owner.auth())).andExpect(status().isNoContent());
        Owner afterLogout = TestUsers.login(mvc, owner.email(), TestUsers.PASSWORD);
        mvc.perform(get(base + "/card/access").with(afterLogout.auth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.remainingSeconds").value(0));
        mvc.perform(post(base + "/card/details").with(afterLogout.auth()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void loanOfferRoundsDownWithoutChangingExactRepayments() throws Exception {
        assertThat(getJson(base).path("maximumLoan12MonthsCents").asInt()).isEqualTo(70_000);
        assertThat(quote(70_000, 12).path("principalCents").asInt()).isEqualTo(70_000);
        mvc.perform(
                        request(
                                base + "/loans/quote",
                                payload("principalCents", 70001, "months", 12),
                                UUID.randomUUID().toString(),
                                null))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void legacyCardLimitRoundsOnlyAfterOutstandingDebtFits() throws Exception {
        issue();
        jdbc.update(
                "update credit_cards set limit_cents=? where account_id=?",
                21_999,
                owner.accountId());
        String buy =
                auth(
                        payload(
                                "type",
                                "CARD_PURCHASE",
                                "amountCents",
                                21000,
                                "description",
                                "Loja",
                                "installments",
                                1));
        ok(
                base + "/card/purchases",
                payload("amountCents", 21000, "merchant", "Loja", "installments", 1),
                UUID.randomUUID().toString(),
                buy);
        JsonNode before = getJson(base + "/card");
        assertThat(before.path("totalLimitCents").asInt()).isEqualTo(21_999);
        assertThat(before.path("usedLimitCents").asInt()).isEqualTo(21_000);
        String firstPay =
                auth(payload("type", "CARD_PAYMENT", "amountCents", 999, "description", "2027-01"));
        ok(
                base + "/card/invoices/2027-01/payments",
                payload("amountCents", 999),
                UUID.randomUUID().toString(),
                firstPay);
        assertThat(getJson(base + "/card").path("totalLimitCents").asInt()).isEqualTo(21_999);
        String secondPay =
                auth(payload("type", "CARD_PAYMENT", "amountCents", 1, "description", "2027-01"));
        ok(
                base + "/card/invoices/2027-01/payments",
                payload("amountCents", 1),
                UUID.randomUUID().toString(),
                secondPay);
        JsonNode after = getJson(base + "/card");
        assertThat(after.path("totalLimitCents").asInt()).isEqualTo(20_000);
        assertThat(after.path("usedLimitCents").asInt()).isEqualTo(20_000);
        assertThat(after.path("availableLimitCents").asInt()).isZero();
        assertThat(getJson(base + "/card/invoices").get(0).path("remainingCents").asInt())
                .isEqualTo(20_000);
        assertThat(getJson("/accounts/" + owner.accountId()).asInt()).isEqualTo(299_000);
    }

    @Test
    void catalogHasDiversePricesAndRandomReadDoesNotMoveMoney() throws Exception {
        issue();
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from credit_purchase_catalog", Integer.class))
                .isEqualTo(42);
        assertThat(
                        jdbc.queryForObject(
                                "select min(amount_cents) from credit_purchase_catalog",
                                Integer.class))
                .isLessThan(1000);
        assertThat(
                        jdbc.queryForObject(
                                "select max(amount_cents) from credit_purchase_catalog",
                                Integer.class))
                .isGreaterThan(500000);
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from credit_purchase_catalog where"
                                    + " max_installments=1",
                                Integer.class))
                .isGreaterThan(10);
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from credit_purchase_catalog where"
                                    + " max_installments=12",
                                Integer.class))
                .isGreaterThan(0);
        JsonNode before = getJson("/accounts/" + owner.accountId() + "/statement");
        JsonNode first = getJson(base + "/card/catalog");
        assertThat(first.path("story").asText()).isNotBlank();
        assertThat(first.path("amountCents").asInt()).isLessThanOrEqualTo(20_000);
        assertThat(first.path("catalogId").asText()).isNotBlank();
        JsonNode second =
                getJson(base + "/card/catalog?exclude=" + first.path("catalogId").asText());
        assertThat(second.path("catalogId").asText())
                .isNotEqualTo(first.path("catalogId").asText());
        assertThat(second.path("amountCents").asInt()).isLessThanOrEqualTo(20_000);
        assertThat(getJson("/accounts/" + owner.accountId() + "/statement")).isEqualTo(before);
        assertThat(getJson(base + "/card").path("usedLimitCents").asInt()).isZero();
        Owner other = TestUsers.register(mvc);
        mvc.perform(get(base + "/card/catalog").with(other.auth()))
                .andExpect(status().isForbidden());
    }

    @Test
    void catalogUsesRemainingLimitAndAllowsTheOnlyAffordableItemToRepeat() throws Exception {
        issue();
        String token =
                auth(
                        payload(
                                "type",
                                "CARD_PURCHASE",
                                "amountCents",
                                19_350,
                                "description",
                                "Loja",
                                "installments",
                                1));
        ok(
                base + "/card/purchases",
                payload("amountCents", 19_350, "merchant", "Loja", "installments", 1),
                UUID.randomUUID().toString(),
                token);
        assertThat(getJson(base + "/card").path("availableLimitCents").asInt()).isEqualTo(650);
        JsonNode first = getJson(base + "/card/catalog");
        assertThat(first.path("amountCents").asInt()).isEqualTo(650);
        JsonNode repeated =
                getJson(base + "/card/catalog?exclude=" + first.path("catalogId").asText());
        assertThat(repeated.path("catalogId").asText()).isEqualTo(first.path("catalogId").asText());
        String last =
                auth(
                        payload(
                                "type",
                                "CARD_PURCHASE",
                                "amountCents",
                                650,
                                "description",
                                "Loja",
                                "installments",
                                1));
        ok(
                base + "/card/purchases",
                payload("amountCents", 650, "merchant", "Loja", "installments", 1),
                UUID.randomUUID().toString(),
                last);
        mvc.perform(get(base + "/card/catalog").with(owner.auth()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("CREDIT_CATALOG_UNAVAILABLE"));
    }

    @Test
    void catalogAuthorizationBindsIdAndServerEnforcesPriceMerchantAndInstallmentCap()
            throws Exception {
        issue();
        String id =
                jdbc.queryForObject(
                        "select catalog_id::text from credit_purchase_catalog where item_name=?",
                        String.class,
                        "Café com uma amiga");
        int amount = 4790;
        String merchant = "Cafeteria do Bairro";
        String badInstallments =
                auth(
                        payload(
                                "type",
                                "CARD_PURCHASE",
                                "amountCents",
                                amount,
                                "description",
                                merchant,
                                "installments",
                                2,
                                "toAccountId",
                                id));
        mvc.perform(
                        request(
                                base + "/card/purchases",
                                payload(
                                        "amountCents",
                                        amount,
                                        "merchant",
                                        merchant,
                                        "installments",
                                        2,
                                        "catalogId",
                                        id),
                                UUID.randomUUID().toString(),
                                badInstallments))
                .andExpect(status().isBadRequest());
        String badAmount =
                auth(
                        payload(
                                "type",
                                "CARD_PURCHASE",
                                "amountCents",
                                amount - 1,
                                "description",
                                merchant,
                                "installments",
                                1,
                                "toAccountId",
                                id));
        mvc.perform(
                        request(
                                base + "/card/purchases",
                                payload(
                                        "amountCents",
                                        amount - 1,
                                        "merchant",
                                        merchant,
                                        "installments",
                                        1,
                                        "catalogId",
                                        id),
                                UUID.randomUUID().toString(),
                                badAmount))
                .andExpect(status().isBadRequest());
        String badMerchant =
                auth(
                        payload(
                                "type",
                                "CARD_PURCHASE",
                                "amountCents",
                                amount,
                                "description",
                                "Outra loja",
                                "installments",
                                1,
                                "toAccountId",
                                id));
        mvc.perform(
                        request(
                                base + "/card/purchases",
                                payload(
                                        "amountCents",
                                        amount,
                                        "merchant",
                                        "Outra loja",
                                        "installments",
                                        1,
                                        "catalogId",
                                        id),
                                UUID.randomUUID().toString(),
                                badMerchant))
                .andExpect(status().isBadRequest());
        String goodIntent =
                payload(
                        "type",
                        "CARD_PURCHASE",
                        "amountCents",
                        amount,
                        "description",
                        merchant,
                        "installments",
                        1,
                        "toAccountId",
                        id);
        String wrongId = auth(goodIntent);
        mvc.perform(
                        request(
                                base + "/card/purchases",
                                payload(
                                        "amountCents",
                                        amount,
                                        "merchant",
                                        merchant,
                                        "installments",
                                        1),
                                UUID.randomUUID().toString(),
                                wrongId))
                .andExpect(status().isForbidden());
        assertThat(getJson(base + "/card").path("usedLimitCents").asInt()).isZero();
        String good = auth(goodIntent);
        String body =
                payload(
                        "amountCents",
                        amount,
                        "merchant",
                        merchant,
                        "installments",
                        1,
                        "catalogId",
                        id);
        String key = UUID.randomUUID().toString();
        JsonNode purchase = ok(base + "/card/purchases", body, key, good);
        assertThat(purchase.path("catalogId").asText()).isEqualTo(id);
        assertThat(purchase.path("itemName").asText()).isEqualTo("Café com uma amiga");
        assertThat(ok(base + "/card/purchases", body, key, null)).isEqualTo(purchase);
        assertThat(getJson(base + "/card").path("usedLimitCents").asInt()).isEqualTo(amount);
        assertThat(
                        getJson(base + "/card/invoices")
                                .get(0)
                                .path("purchases")
                                .get(0)
                                .path("itemName")
                                .asText())
                .isEqualTo("Café com uma amiga");
    }

    @Test
    void anticipationSettlesFarthestUnpaidInstallmentsAndReleasesNominalLimit() throws Exception {
        issue();
        String buy =
                auth(
                        payload(
                                "type",
                                "CARD_PURCHASE",
                                "amountCents",
                                12000,
                                "description",
                                "Loja",
                                "installments",
                                4));
        ok(
                base + "/card/purchases",
                payload("amountCents", 12000, "merchant", "Loja", "installments", 4),
                UUID.randomUUID().toString(),
                buy);
        // An ordinary partial payment of a future invoice remains valid and reduces the line
        // available to anticipate.
        String ordinary =
                auth(
                        payload(
                                "type",
                                "CARD_PAYMENT",
                                "amountCents",
                                1000,
                                "description",
                                "2027-04"));
        ok(
                base + "/card/invoices/2027-04/payments",
                payload("amountCents", 1000),
                UUID.randomUUID().toString(),
                ordinary);
        assertThat(getJson(base + "/card/anticipation").path("availableInstallments").asInt())
                .isEqualTo(3);
        JsonNode quote =
                ok(
                        base + "/card/anticipation/quote",
                        payload("installments", 2),
                        UUID.randomUUID().toString(),
                        null);
        assertThat(quote.path("lines").get(0).path("month").asText()).isEqualTo("2027-04");
        assertThat(quote.path("lines").get(0).path("installmentNumber").asInt()).isEqualTo(4);
        assertThat(quote.path("lines").get(1).path("month").asText()).isEqualTo("2027-03");
        assertThat(quote.path("nominalCents").asInt()).isEqualTo(5000);
        assertThat(quote.path("discountCents").asInt()).isEqualTo(120);
        assertThat(quote.path("amountCents").asInt()).isEqualTo(4880);
        String q = quote.path("quoteId").asText();
        String body = payload("quoteId", q, "amountCents", 4880);
        String key = UUID.randomUUID().toString();
        mvc.perform(request(base + "/card/anticipation/payments", body, key, null))
                .andExpect(status().isUnauthorized());
        String wrong =
                auth(payload("type", "CARD_ANTICIPATION", "toAccountId", q, "amountCents", 4881));
        mvc.perform(request(base + "/card/anticipation/payments", body, key, wrong))
                .andExpect(status().isForbidden());
        String token =
                auth(payload("type", "CARD_ANTICIPATION", "toAccountId", q, "amountCents", 4880));
        JsonNode payment = ok(base + "/card/anticipation/payments", body, key, token);
        assertThat(payment.path("transaction").path("type").asText())
                .isEqualTo("CARD_ANTICIPATION");
        assertThat(payment.path("transaction").path("amountCents").asInt()).isEqualTo(4880);
        assertThat(ok(base + "/card/anticipation/payments", body, key, null)).isEqualTo(payment);
        assertThat(getJson(base + "/card").path("availableLimitCents").asInt()).isEqualTo(14000);
        assertThat(getJson(base + "/card").path("currentInvoiceCents").asInt()).isEqualTo(3000);
        JsonNode invoices = getJson(base + "/card/invoices");
        assertThat(invoices.get(3).path("status").asText()).isEqualTo("PAID");
        assertThat(invoices.get(3).path("paidCents").asInt()).isEqualTo(3000);
        assertThat(invoices.get(3).path("discountCents").asInt()).isEqualTo(60);
        assertThat(invoices.get(3).path("purchases").get(0).path("anticipatedCents").asInt())
                .isEqualTo(2000);
        assertThat(getJson(base + "/card/anticipation").path("availableInstallments").asInt())
                .isEqualTo(1);
        assertThat(getJson("/accounts/" + owner.accountId()).asInt()).isEqualTo(294120);
        assertThat(getJson(base).path("outstandingDebtCents").asInt()).isEqualTo(6000);
        String duplicate =
                auth(payload("type", "CARD_ANTICIPATION", "toAccountId", q, "amountCents", 4880));
        mvc.perform(
                        request(
                                base + "/card/anticipation/payments",
                                body,
                                UUID.randomUUID().toString(),
                                duplicate))
                .andExpect(status().isConflict());
        assertThat(getJson("/accounts/" + owner.accountId()).asInt()).isEqualTo(294120);
        Owner other = TestUsers.register(mvc);
        mvc.perform(get(base + "/card/anticipation").with(other.auth()))
                .andExpect(status().isForbidden());
        mvc.perform(
                        post(base + "/card/anticipation/quote")
                                .with(other.auth())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(payload("installments", 1)))
                .andExpect(status().isForbidden());
    }

    @Test
    void anticipationLineCannotReferenceAnotherAccountsPurchase() throws Exception {
        issue();
        String buy =
                auth(
                        payload(
                                "type",
                                "CARD_PURCHASE",
                                "amountCents",
                                9000,
                                "description",
                                "Loja",
                                "installments",
                                3));
        ok(
                base + "/card/purchases",
                payload("amountCents", 9000, "merchant", "Loja", "installments", 3),
                UUID.randomUUID().toString(),
                buy);
        JsonNode quote =
                ok(
                        base + "/card/anticipation/quote",
                        payload("installments", 1),
                        UUID.randomUUID().toString(),
                        null);
        UUID quoteId = UUID.fromString(quote.path("quoteId").asText());
        int amount = quote.path("amountCents").asInt();
        String token =
                auth(
                        payload(
                                "type",
                                "CARD_ANTICIPATION",
                                "toAccountId",
                                quoteId,
                                "amountCents",
                                amount));
        ok(
                base + "/card/anticipation/payments",
                payload("quoteId", quoteId, "amountCents", amount),
                UUID.randomUUID().toString(),
                token);
        UUID originalOwner = owner.accountId();
        UUID originalPurchase =
                UUID.fromString(quote.path("lines").get(0).path("purchaseId").asText());

        owner = TestUsers.register(mvc);
        base = "/accounts/" + owner.accountId() + "/credit";
        mvc.perform(
                        post("/accounts/" + owner.accountId() + "/security/pin")
                                .with(owner.auth())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(payload("pin", PIN, "pinConfirmation", PIN)))
                .andExpect(status().isCreated());
        issue();
        String otherBuy =
                auth(
                        payload(
                                "type",
                                "CARD_PURCHASE",
                                "amountCents",
                                9000,
                                "description",
                                "Loja",
                                "installments",
                                3));
        ok(
                base + "/card/purchases",
                payload("amountCents", 9000, "merchant", "Loja", "installments", 3),
                UUID.randomUUID().toString(),
                otherBuy);
        UUID otherPurchase =
                jdbc.queryForObject(
                        "select purchase_id from credit_card_purchases where account_id = ?",
                        UUID.class,
                        owner.accountId());
        int number = quote.path("lines").get(0).path("installmentNumber").asInt();
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from credit_card_installments where purchase_id=?"
                                    + " and installment_number=?",
                                Integer.class,
                                otherPurchase,
                                number))
                .isEqualTo(1);

        // The anticipation header and installment both exist: only the ownership constraint can
        // reject this update.
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () ->
                                jdbc.update(
                                        """
update credit_card_anticipation_lines set purchase_id=?
where account_id=? and quote_id=? and purchase_id=? and installment_number=?
""",
                                        otherPurchase,
                                        originalOwner,
                                        quoteId,
                                        originalPurchase,
                                        number))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class)
                .hasRootCauseInstanceOf(org.postgresql.util.PSQLException.class)
                .hasMessageContaining("credit_anticipation_purchase_owner_fk");
        assertThat(
                        jdbc.queryForObject(
                                "select purchase_id from credit_card_anticipation_lines where"
                                    + " account_id=? and quote_id=?",
                                UUID.class,
                                originalOwner,
                                quoteId))
                .isEqualTo(originalPurchase);
    }

    @Test
    void anticipationRevalidatesQuoteAfterOrdinaryPaymentAndExpiry() throws Exception {
        issue();
        String buy =
                auth(
                        payload(
                                "type",
                                "CARD_PURCHASE",
                                "amountCents",
                                9000,
                                "description",
                                "Loja",
                                "installments",
                                3));
        ok(
                base + "/card/purchases",
                payload("amountCents", 9000, "merchant", "Loja", "installments", 3),
                UUID.randomUUID().toString(),
                buy);
        JsonNode q =
                ok(
                        base + "/card/anticipation/quote",
                        payload("installments", 1),
                        UUID.randomUUID().toString(),
                        null);
        String regular =
                auth(payload("type", "CARD_PAYMENT", "description", "2027-03", "amountCents", 500));
        ok(
                base + "/card/invoices/2027-03/payments",
                payload("amountCents", 500),
                UUID.randomUUID().toString(),
                regular);
        String id = q.path("quoteId").asText();
        int cents = q.path("amountCents").asInt();
        String stale =
                auth(payload("type", "CARD_ANTICIPATION", "toAccountId", id, "amountCents", cents));
        mvc.perform(
                        request(
                                base + "/card/anticipation/payments",
                                payload("quoteId", id, "amountCents", cents),
                                UUID.randomUUID().toString(),
                                stale))
                .andExpect(status().isConflict());
        JsonNode fresh =
                ok(
                        base + "/card/anticipation/quote",
                        payload("installments", 1),
                        UUID.randomUUID().toString(),
                        null);
        assertThat(fresh.path("nominalCents").asInt()).isEqualTo(2500);
        clock.advanceSeconds(601);
        String freshId = fresh.path("quoteId").asText();
        int freshAmount = fresh.path("amountCents").asInt();
        String expired =
                auth(
                        payload(
                                "type",
                                "CARD_ANTICIPATION",
                                "toAccountId",
                                freshId,
                                "amountCents",
                                freshAmount));
        mvc.perform(
                        request(
                                base + "/card/anticipation/payments",
                                payload("quoteId", freshId, "amountCents", freshAmount),
                                UUID.randomUUID().toString(),
                                expired))
                .andExpect(status().isConflict());
        assertThat(getJson("/accounts/" + owner.accountId()).asInt()).isEqualTo(299500);
        assertThat(getJson(base + "/card").path("usedLimitCents").asInt()).isEqualTo(8500);
    }

    void issue() throws Exception {
        String token = auth(payload("type", "CARD_ISSUE"));
        ok(base + "/card", "{}", UUID.randomUUID().toString(), token);
    }

    JsonNode quote(int amount, int months) throws Exception {
        return ok(
                base + "/loans/quote",
                payload("principalCents", amount, "months", months),
                UUID.randomUUID().toString(),
                null);
    }

    String auth(String operation) throws Exception {
        String result =
                mvc.perform(
                                post("/accounts/" + owner.accountId() + "/security/authorizations")
                                        .with(owner.auth())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                payload(
                                                        "pin",
                                                        PIN,
                                                        "operation",
                                                        json.readTree(operation))))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        return json.readTree(result).path("token").asText();
    }

    void fund(int amount) throws Exception {
        mvc.perform(
                        post("/accounts/" + owner.accountId() + "/deposits")
                                .with(owner.auth())
                                .header(KEY, UUID.randomUUID().toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(payload("amountCents", amount)))
                .andExpect(status().isOk());
    }

    JsonNode getJson(String path) throws Exception {
        return json.readTree(
                mvc.perform(get(path).with(owner.auth()))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString());
    }

    MockHttpServletRequestBuilder request(String path, String body, String key, String token) {
        var req =
                post(path).with(owner.auth()).contentType(MediaType.APPLICATION_JSON).content(body);
        if (key != null) req.header(KEY, key);
        if (token != null) req.header(AUTH, token);
        return req;
    }

    String payload(Object... pairs) {
        var node = json.createObjectNode();
        for (int i = 0; i < pairs.length; i += 2)
            node.set((String) pairs[i], json.valueToTree(pairs[i + 1]));
        return node.toString();
    }

    JsonNode ok(String path, String body, String key, String token) throws Exception {
        MockHttpServletResponse response =
                mvc.perform(request(path, body, key, token))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse();
        return json.readTree(response.getContentAsString());
    }
}
