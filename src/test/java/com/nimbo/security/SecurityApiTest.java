package com.nimbo.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.nimbo.auth.TestUsers;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.context.WebApplicationContext;

import java.time.Duration;
import java.util.UUID;

// Movement confirmation through the API: PIN, lockout, authorization tokens, and protected outgoing
// routes.
// The test controls the clock to check expiry and lockout duration without waiting.
@SpringBootTest
@Import(SecurityApiTest.ClockConfig.class)
@ExtendWith(OutputCaptureExtension.class)
class SecurityApiTest {

    static final String PIN = TestAuth.PIN;
    static final String WRONG = "975310";

    @TestConfiguration
    static class ClockConfig {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock();
        }
    }

    @Autowired WebApplicationContext context;

    // Each request uses the real logged-in owner of the path account (TestUsers.routedMvc).
    MockMvc mvc;

    @Autowired MutableClock clock;

    @BeforeEach
    void setUp() throws Exception {
        mvc = TestUsers.routedMvc(context);
    }

    // PIN status and registration.

    @Test
    void newAccountHasNoPinAndStatusNeverShowsSecrets() throws Exception {
        UUID id = createAccount();
        mvc.perform(get("/accounts/{id}/security", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pinConfigured").value(false))
                .andExpect(jsonPath("$.pinLocked").value(false))
                .andExpect(jsonPath("$.remainingAttempts").value(5))
                .andExpect(jsonPath("$.device.enabled").value(true))
                .andExpect(jsonPath("$.device.rpId").value("localhost"))
                .andExpect(jsonPath("$.device.credentials", hasSize(0)));

        createPin(id)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.pinConfigured").value(true))
                .andExpect(content().string(not(containsString(PIN))));

        // An unknown account receives the same 403 as another person's account.
        mvc.perform(get("/accounts/{id}/security", UUID.randomUUID()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    void pinCanOnlyBeCreatedOnce() throws Exception {
        UUID id = createAccount();
        createPin(id).andExpect(status().isCreated());
        postJson(
                        "/accounts/" + id + "/security/pin",
                        "{\"pin\": \"135792\", \"pinConfirmation\": \"135792\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PIN_ALREADY_CONFIGURED"));
        // The original PIN remains valid.
        verify(id, PIN).andExpect(status().isNoContent());
        verify(id, "135792").andExpect(jsonPath("$.code").value("PIN_INCORRECT"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"12345", "1234567", "12a456", " 24681", "２４６８１０", ""})
    void rejectsPinsThatAreNotSixDigits(String pin) throws Exception {
        UUID id = createAccount();
        postJson(
                        "/accounts/" + id + "/security/pin",
                        "{\"pin\": \"" + pin + "\", \"pinConfirmation\": \"" + pin + "\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PIN_FORMAT"));
        securityOf(id).andExpect(jsonPath("$.pinConfigured").value(false));
    }

    @Test
    void rejectsNumericJsonWeakPinsAndMismatchedConfirmation() throws Exception {
        UUID id = createAccount();
        postJson(
                        "/accounts/" + id + "/security/pin",
                        "{\"pin\": 246810, \"pinConfirmation\": 246810}")
                .andExpect(status().isBadRequest());
        for (String weak :
                new String[] {
                    "000000", "777777", "123456", "654321", "012345", "987654", "121212", "909090",
                    "123123", "456456", "112233", "998877", "119922"
                }) {
            postJson(
                            "/accounts/" + id + "/security/pin",
                            "{\"pin\": \"" + weak + "\", \"pinConfirmation\": \"" + weak + "\"}")
                    .andExpect(jsonPath("$.code").value("WEAK_PIN"));
        }
        postJson(
                        "/accounts/" + id + "/security/pin",
                        "{\"pin\": \"" + PIN + "\", \"pinConfirmation\": \"246811\"}")
                .andExpect(jsonPath("$.code").value("PIN_CONFIRMATION_MISMATCH"));
        postJson("/accounts/" + id + "/security/pin", "{\"pin\": \"" + PIN + "\"}")
                .andExpect(jsonPath("$.code").value("PIN_CONFIRMATION_MISMATCH"));
        securityOf(id).andExpect(jsonPath("$.pinConfigured").value(false));
    }

    @Test
    void changingThePinRequiresTheCurrentOne() throws Exception {
        UUID id = createAccount();
        createPin(id);
        changePin(id, WRONG, "135792")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PIN_INCORRECT"))
                .andExpect(jsonPath("$.remainingAttempts").value(4));
        for (String weak : new String[] {"121212", "123123", "112233"}) {
            changePin(id, PIN, weak)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("WEAK_PIN"));
        }
        changePin(id, PIN, "135792").andExpect(status().isOk());
        verify(id, PIN).andExpect(jsonPath("$.code").value("PIN_INCORRECT"));
        verify(id, "135792").andExpect(status().isNoContent());
    }

    @Test
    void changingWithoutAPinIsNotPossible() throws Exception {
        UUID id = createAccount();
        changePin(id, PIN, "135792")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PIN_NOT_CONFIGURED"));
    }

    // Attempts and lockout.

    @Test
    void fiveWrongPinsLockTheAccountForAShortTime() throws Exception {
        UUID id = createAccount();
        UUID other = createAccount();
        createPin(id);
        createPin(other);

        for (int left = 4; left >= 1; left--) {
            verify(id, WRONG)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("PIN_INCORRECT"))
                    .andExpect(jsonPath("$.remainingAttempts").value(left));
        }
        verify(id, WRONG)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("PIN_LOCKED"))
                .andExpect(jsonPath("$.retryAfterSeconds").value(300))
                .andExpect(header().string("Retry-After", "300"));

        // Even the correct PIN cannot obtain authorization during lockout.
        verify(id, PIN).andExpect(jsonPath("$.code").value("PIN_LOCKED"));
        authorize(id, TestAuth.withdrawal(100), PIN)
                .andExpect(jsonPath("$.code").value("PIN_LOCKED"));
        securityOf(id)
                .andExpect(jsonPath("$.pinLocked").value(true))
                .andExpect(jsonPath("$.remainingAttempts").value(0));
        // Lockouts are scoped to individual accounts.
        verify(other, PIN).andExpect(status().isNoContent());

        clock.advance(Duration.ofMinutes(5));
        securityOf(id)
                .andExpect(jsonPath("$.pinLocked").value(false))
                .andExpect(jsonPath("$.remainingAttempts").value(5));
        verify(id, PIN).andExpect(status().isNoContent());
    }

    @Test
    void correctPinResetsTheFailureCounter() throws Exception {
        UUID id = createAccount();
        createPin(id);
        verify(id, WRONG);
        verify(id, WRONG);
        verify(id, PIN).andExpect(status().isNoContent());
        verify(id, WRONG).andExpect(jsonPath("$.remainingAttempts").value(4));
    }

    @Test
    void authorizationWithoutPinConfiguredIsRefused() throws Exception {
        UUID id = createAccountWith(1_000);
        authorize(id, TestAuth.withdrawal(100), PIN)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PIN_NOT_CONFIGURED"));
    }

    @Test
    void invalidOperationDoesNotSpendAnAttempt() throws Exception {
        UUID id = createAccount();
        createPin(id);
        authorize(id, "{\"type\": \"WITHDRAWAL\", \"amountCents\": 0}", WRONG)
                .andExpect(jsonPath("$.code").value("INVALID_AMOUNT"));
        authorize(id, "{\"amountCents\": 10}", WRONG)
                .andExpect(jsonPath("$.code").value("INVALID_OPERATION"));
        authorize(id, "{\"type\": \"TRANSFER\", \"amountCents\": 10}", WRONG)
                .andExpect(jsonPath("$.code").value("INVALID_OPERATION"));
        authorize(id, TestAuth.pix("a@nimbo.test", null, null, 10, null), WRONG)
                .andExpect(jsonPath("$.code").value("PIX_KEY_ID_REQUIRED"));
        securityOf(id).andExpect(jsonPath("$.remainingAttempts").value(5));
    }

    // Outgoing routes without authorization, intentionally exercised.

    @Test
    void outgoingRoutesRequireAuthorization() throws Exception {
        UUID alice = createAccountWith(1_000);
        UUID bob = createAccount();
        createPin(alice);
        String email = "sem.token." + tag() + "@nimbo.test";
        postJson("/accounts/" + bob + "/pix-keys", "{\"key\": \"" + email + "\"}")
                .andExpect(status().isCreated());
        String keyId = lookupKeyId(alice, email);

        postJson("/accounts/" + alice + "/withdrawals", "{\"amountCents\": 100}")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHORIZATION_REQUIRED"));
        postJson("/transfers", transferJson(alice, bob, 100))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHORIZATION_REQUIRED"));
        postJson("/accounts/" + alice + "/pix/transfers", pixJson(email, keyId, 100, null))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHORIZATION_REQUIRED"));
        withToken("/transfers", transferJson(alice, bob, 100), "   ")
                .andExpect(jsonPath("$.code").value("AUTHORIZATION_REQUIRED"));
        withToken("/transfers", transferJson(alice, bob, 100), "inventado")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTHORIZATION_INVALID"));

        assertUntouched(alice, 1_000, 1);
        assertUntouched(bob, 0, 0);
    }

    @Test
    void creditsBalanceAndStatementStayOpen() throws Exception {
        UUID id = createAccount();
        postJson("/accounts/" + id + "/deposits", "{\"amountCents\": 500}")
                .andExpect(status().isOk());
        mvc.perform(get("/accounts/{id}", id)).andExpect(content().string("500"));
        mvc.perform(get("/accounts/{id}/statement", id))
                .andExpect(jsonPath("$.balanceCents").value(500));
    }

    // Single-use token bound to operation contents.

    @Test
    void tokenIsSingleUse() throws Exception {
        UUID alice = createAccountWith(1_000);
        createPin(alice);
        String token = token(alice, TestAuth.withdrawal(100));

        withToken("/accounts/" + alice + "/withdrawals", "{\"amountCents\": 100}", token)
                .andExpect(status().isOk());
        withToken("/accounts/" + alice + "/withdrawals", "{\"amountCents\": 100}", token)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTHORIZATION_ALREADY_USED"));
        assertUntouched(alice, 900, 2);
    }

    @Test
    void tokenForAnotherAmountOrDestinationIsRejectedAndBurned() throws Exception {
        UUID alice = createAccountWith(1_000);
        UUID bob = createAccount();
        UUID carol = createAccount();
        createPin(alice);

        String token = token(alice, TestAuth.transfer(bob, 100));
        withToken("/transfers", transferJson(alice, bob, 101), token)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTHORIZATION_MISMATCH"));
        // The tampered attempt consumed the token, so even the original operation is now rejected.
        withToken("/transfers", transferJson(alice, bob, 100), token)
                .andExpect(jsonPath("$.code").value("AUTHORIZATION_ALREADY_USED"));

        withToken(
                        "/transfers",
                        transferJson(alice, carol, 100),
                        token(alice, TestAuth.transfer(bob, 100)))
                .andExpect(jsonPath("$.code").value("AUTHORIZATION_MISMATCH"));
        // Transfer authorization cannot authorize a withdrawal, and vice versa.
        withToken(
                        "/accounts/" + alice + "/withdrawals",
                        "{\"amountCents\": 100}",
                        token(alice, TestAuth.transfer(bob, 100)))
                .andExpect(jsonPath("$.code").value("AUTHORIZATION_MISMATCH"));
        withToken(
                        "/transfers",
                        transferJson(alice, bob, 100),
                        token(alice, TestAuth.withdrawal(100)))
                .andExpect(jsonPath("$.code").value("AUTHORIZATION_MISMATCH"));

        assertUntouched(alice, 1_000, 1);
        assertUntouched(bob, 0, 0);
        assertUntouched(carol, 0, 0);
    }

    @Test
    void tokenFromAnotherAccountIsRejected() throws Exception {
        UUID alice = createAccountWith(1_000);
        UUID mallory = createAccountWith(1_000);
        createPin(alice);
        createPin(mallory);
        // Mallory confirms with their own PIN and attempts to withdraw from Alice's account using
        // that token.
        String token = token(mallory, TestAuth.withdrawal(100));
        withToken("/accounts/" + alice + "/withdrawals", "{\"amountCents\": 100}", token)
                .andExpect(jsonPath("$.code").value("AUTHORIZATION_MISMATCH"));
        // Requested authorization on Alice's account requires Alice's PIN.
        authorize(alice, TestAuth.withdrawal(100), "135792")
                .andExpect(jsonPath("$.code").value("PIN_INCORRECT"));
        assertUntouched(alice, 1_000, 1);
    }

    @Test
    void pixTokenIsBoundToKeyKeyIdAmountAndDescription() throws Exception {
        UUID alice = createAccountWith(10_000);
        UUID bob = createAccount();
        createPin(alice);
        String email = "intent." + tag() + "@nimbo.test";
        postJson("/accounts/" + bob + "/pix-keys", "{\"key\": \"" + email + "\"}")
                .andExpect(status().isCreated());
        String keyId = lookupKeyId(alice, email);
        String path = "/accounts/" + alice + "/pix/transfers";

        String token = token(alice, TestAuth.pix(email, null, keyId, 500, "Almoço"));
        withToken(path, pixJson(email, keyId, 500, "Jantar"), token)
                .andExpect(jsonPath("$.code").value("AUTHORIZATION_MISMATCH"));
        withToken(
                        path,
                        pixJson(email, keyId, 501, "Almoço"),
                        token(alice, TestAuth.pix(email, null, keyId, 500, "Almoço")))
                .andExpect(jsonPath("$.code").value("AUTHORIZATION_MISMATCH"));
        withToken(
                        path,
                        pixJson(email, UUID.randomUUID().toString(), 500, "Almoço"),
                        token(alice, TestAuth.pix(email, null, keyId, 500, "Almoço")))
                .andExpect(jsonPath("$.code").value("AUTHORIZATION_MISMATCH"));
        assertUntouched(alice, 10_000, 1);

        // Normalization is identical on both sides: uppercase key input and spaces in the
        // description.
        withToken(
                        path,
                        pixJson(email.toUpperCase(), keyId, 500, "  Almoço "),
                        token(alice, TestAuth.pix(email, "EMAIL", keyId, 500, "Almoço")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.description").value("Almoço"));
        mvc.perform(get("/accounts/{id}", bob)).andExpect(content().string("500"));
    }

    @Test
    void expiredTokenIsRejectedWithoutMovingMoney() throws Exception {
        UUID alice = createAccountWith(1_000);
        createPin(alice);
        String expected = clock.instant().plus(Duration.ofMinutes(2)).toString();
        String body =
                authorize(alice, TestAuth.withdrawal(100), PIN)
                        .andExpect(jsonPath("$.expiresAt").value(expected))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        String token = JsonPath.read(body, "$.token");
        clock.advance(Duration.ofMinutes(2));
        withToken("/accounts/" + alice + "/withdrawals", "{\"amountCents\": 100}", token)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTHORIZATION_EXPIRED"));
        assertUntouched(alice, 1_000, 1);
    }

    @Test
    void refusedOperationStillSpendsTheTokenButKeepsBalance() throws Exception {
        UUID alice = createAccountWith(1_000);
        createPin(alice);
        String token = token(alice, TestAuth.withdrawal(5_000));
        withToken("/accounts/" + alice + "/withdrawals", "{\"amountCents\": 5000}", token)
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_FUNDS"));
        withToken("/accounts/" + alice + "/withdrawals", "{\"amountCents\": 5000}", token)
                .andExpect(jsonPath("$.code").value("AUTHORIZATION_ALREADY_USED"));
        assertUntouched(alice, 1_000, 1);
    }

    @Test
    void responsesAndLogsNeverContainPinOrToken(CapturedOutput output) throws Exception {
        UUID alice = createAccountWith(1_000);
        String pin = "802461";
        postJson(
                        "/accounts/" + alice + "/security/pin",
                        "{\"pin\": \"" + pin + "\", \"pinConfirmation\": \"" + pin + "\"}")
                .andExpect(content().string(not(containsString(pin))));
        String body =
                authorize(alice, TestAuth.withdrawal(100), pin)
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.method").value("PIN"))
                        .andExpect(content().string(not(containsString(pin))))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        String token = JsonPath.read(body, "$.token");
        assertThat(token).matches("[A-Za-z0-9_-]{43}");
        verify(alice, "802460").andExpect(content().string(not(containsString("802460"))));
        withToken("/accounts/" + alice + "/withdrawals", "{\"amountCents\": 100}", token)
                .andExpect(status().isOk());
        withToken("/accounts/" + alice + "/withdrawals", "{\"amountCents\": 100}", token)
                .andExpect(content().string(not(containsString(token))));

        assertThat(output.getAll())
                .doesNotContain(pin)
                .doesNotContain("802460")
                .doesNotContain(token);
        assertThat(new SecurityController.PinRequest(pin.toCharArray()).toString())
                .doesNotContain(pin);
    }

    // Test helpers.

    private ResultActions createPin(UUID id) throws Exception {
        return postJson(
                "/accounts/" + id + "/security/pin",
                "{\"pin\": \"" + PIN + "\", \"pinConfirmation\": \"" + PIN + "\"}");
    }

    @Test
    void recentPurchaseWindowIsFixedAndCannotAuthorizeOtherMovements() throws Exception {
        UUID id = createAccount();
        createPin(id).andExpect(status().isCreated());
        String path = "/accounts/" + id + "/security/purchase-authorizations";
        String purchase =
                "{\"type\":\"CARD_PURCHASE\",\"amountCents\":1200,\"description\":\"Loja\",\"installments\":1,\"toAccountId\":\""
                        + UUID.randomUUID()
                        + "\"}";
        String envelope = "{\"operation\":" + purchase + "}";
        postJson(path, envelope)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RECENT_PURCHASE_REQUIRED"));
        authorize(id, purchase, PIN).andExpect(status().isCreated());
        clock.advance(Duration.ofMinutes(4));
        postJson(path, envelope)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.method").value("RECENT_PURCHASE"))
                .andExpect(
                        jsonPath("$.expiresAt")
                                .value(clock.instant().plus(Duration.ofMinutes(1)).toString()));
        postJson(
                        path,
                        "{\"operation\":{\"type\":\"CARD_PAYMENT\",\"amountCents\":100,\"description\":\"2027-01\"}}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_OPERATION"));
        clock.advance(Duration.ofMinutes(1));
        postJson(path, envelope)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RECENT_PURCHASE_REQUIRED"));
    }

    @Test
    void changingPinRevokesRecentPurchaseWindow() throws Exception {
        UUID id = createAccount();
        createPin(id).andExpect(status().isCreated());
        String purchase =
                "{\"type\":\"CARD_PURCHASE\",\"amountCents\":800,\"description\":\"Loja\",\"installments\":1,\"toAccountId\":\""
                        + UUID.randomUUID()
                        + "\"}";
        authorize(id, purchase, PIN).andExpect(status().isCreated());
        String path = "/accounts/" + id + "/security/purchase-authorizations";
        String envelope = "{\"operation\":" + purchase + "}";
        postJson(path, envelope).andExpect(status().isCreated());
        changePin(id, PIN, "135792").andExpect(status().isOk());
        postJson(path, envelope)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RECENT_PURCHASE_REQUIRED"));
    }

    private ResultActions changePin(UUID id, String current, String next) throws Exception {
        return mvc.perform(
                put("/accounts/{id}/security/pin", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                "{\"currentPin\": \""
                                        + current
                                        + "\", \"newPin\": \""
                                        + next
                                        + "\", \"newPinConfirmation\": \""
                                        + next
                                        + "\"}"));
    }

    private ResultActions verify(UUID id, String pin) throws Exception {
        return postJson(
                "/accounts/" + id + "/security/pin/verification", "{\"pin\": \"" + pin + "\"}");
    }

    private ResultActions securityOf(UUID id) throws Exception {
        return mvc.perform(get("/accounts/{id}/security", id));
    }

    private ResultActions authorize(UUID id, String operation, String pin) throws Exception {
        return postJson(
                "/accounts/" + id + "/security/authorizations",
                "{\"pin\": \"" + pin + "\", \"operation\": " + operation + "}");
    }

    private String token(UUID id, String operation) throws Exception {
        return JsonPath.read(
                authorize(id, operation, PIN)
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(),
                "$.token");
    }

    private ResultActions withToken(String path, String json, String token) throws Exception {
        return TestAuth.postWithToken(mvc, path, json, token);
    }

    private ResultActions postJson(String path, String json) throws Exception {
        return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private String lookupKeyId(UUID payer, String key) throws Exception {
        return JsonPath.read(
                mvc.perform(get("/accounts/{id}/pix/recipient", payer).param("key", key))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(),
                "$.keyId");
    }

    private static String transferJson(UUID from, UUID to, int cents) {
        return "{\"fromAccountId\": \""
                + from
                + "\", \"toAccountId\": \""
                + to
                + "\", \"amountCents\": "
                + cents
                + "}";
    }

    private static String pixJson(String key, String keyId, int cents, String description) {
        return "{\"key\": \""
                + key
                + "\", \"keyId\": \""
                + keyId
                + "\", \"amountCents\": "
                + cents
                + (description == null ? "" : ", \"description\": \"" + description + "\"")
                + "}";
    }

    private void assertUntouched(UUID id, int balance, int entries) throws Exception {
        mvc.perform(get("/accounts/{id}/statement", id))
                .andExpect(jsonPath("$.balanceCents").value(balance))
                .andExpect(jsonPath("$.transactions", hasSize(entries)));
    }

    private UUID createAccount() throws Exception {
        return TestUsers.register(mvc).accountId();
    }

    private UUID createAccountWith(int cents) throws Exception {
        UUID id = createAccount();
        postJson("/accounts/" + id + "/deposits", "{\"amountCents\": " + cents + "}")
                .andExpect(status().isOk());
        return id;
    }

    private static String tag() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
