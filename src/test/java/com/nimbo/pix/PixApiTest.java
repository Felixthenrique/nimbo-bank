package com.nimbo.pix;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.nimbo.auth.TestUsers;
import com.nimbo.security.TestAuth;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;

// Exercises simulated Pix through the API: keys, recipient lookup, transfer, and statement.
// Each test uses distinct values because the Spring context and key registry are shared.
// Each request uses the real logged-in owner of its path account (TestUsers.routedMvc).
@SpringBootTest
class PixApiTest {

    @Autowired WebApplicationContext context;

    MockMvc mvc;

    @BeforeEach
    void setUp() throws Exception {
        mvc = TestUsers.routedMvc(context);
    }

    // Key registration.

    @Test
    void registersDetectedKeysInCanonicalForm() throws Exception {
        UUID id = createAccount();
        String tag = tag();

        registerKey(id, "{\"key\": \"  Lia." + tag + "@Nimbo.TEST \"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value("EMAIL"))
                .andExpect(jsonPath("$.value").value("lia." + tag + "@nimbo.test"))
                .andExpect(jsonPath("$.keyId").isString())
                .andExpect(jsonPath("$.accountId").doesNotExist());

        String cpf = freshCpf();
        registerKey(id, "{\"key\": \"" + formatCpf(cpf) + "\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value("CPF"))
                .andExpect(jsonPath("$.value").value(cpf));

        String phone = freshPhone();
        registerKey(
                        id,
                        "{\"key\": \"+55 ("
                                + phone.substring(0, 2)
                                + ") "
                                + phone.substring(2, 7)
                                + "-"
                                + phone.substring(7)
                                + "\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value("PHONE"))
                .andExpect(jsonPath("$.value").value("+55" + phone));

        mvc.perform(get("/accounts/{id}/pix-keys", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[0].type").value("EMAIL"))
                .andExpect(jsonPath("$[2].type").value("PHONE"));
    }

    @Test
    void ambiguousDigitsNeedExplicitType() throws Exception {
        UUID id = createAccount();
        String digits = freshAmbiguous();

        registerKey(id, "{\"key\": \"" + digits + "\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("AMBIGUOUS_PIX_KEY"));
        registerKey(id, "{\"key\": \"" + digits + "\", \"type\": \"PHONE\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.value").value("+55" + digits));
        registerKey(id, "{\"key\": \"" + digits + "\", \"type\": \"CPF\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.value").value(digits));
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "{\"key\": \"ana@gmail.com\"}|INVALID_PIX_KEY",
                "{\"key\": \"123.456.789-00\"}|INVALID_PIX_KEY",
                "{\"key\": \"texto qualquer\"}|INVALID_PIX_KEY",
                "{\"key\": \"\"}|INVALID_PIX_KEY",
                "{}|INVALID_PIX_KEY",
                "{\"key\": \"56dbb96e-b8ce-4cf8-a540-88bef44d51de\"}|INVALID_PIX_KEY",
                "{\"key\": \"x@nimbo.test\", \"type\": \"RANDOM\"}|INVALID_PIX_KEY",
                "{\"key\": \"x@nimbo.test\", \"type\": \"BANANA\"}|MALFORMED_REQUEST"
            })
    void rejectsInvalidKeys(String body, String code) throws Exception {
        UUID id = createAccount();
        registerKey(id, body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(code));
        mvc.perform(get("/accounts/{id}/pix-keys", id)).andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void keyIsUniqueAcrossAccountsRegardlessOfFormatting() throws Exception {
        UUID alice = createAccount();
        UUID bob = createAccount();
        String phone = freshPhone();

        registerKey(alice, "{\"key\": \"" + phone + "\"}").andExpect(status().isCreated());
        registerKey(bob, "{\"key\": \"+55 " + phone + "\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PIX_KEY_ALREADY_REGISTERED"));
        mvc.perform(get("/accounts/{id}/pix-keys", bob)).andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void generatesRandomKeyOnServerAndRemovesKeys() throws Exception {
        UUID id = createAccount();
        String body =
                mvc.perform(post("/accounts/{id}/pix-keys/random", id))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.type").value("RANDOM"))
                        .andExpect(
                                jsonPath(
                                        "$.value",
                                        matchesPattern(
                                                "[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[0-9a-f]{4}-[0-9a-f]{12}")))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        String keyId = JsonPath.read(body, "$.keyId");

        mvc.perform(delete("/accounts/{id}/pix-keys/{keyId}", createAccount(), keyId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PIX_KEY_NOT_FOUND"));
        mvc.perform(delete("/accounts/{id}/pix-keys/{keyId}", id, keyId))
                .andExpect(status().isNoContent());
        mvc.perform(get("/accounts/{id}/pix-keys", id)).andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void limitsKeysPerAccount() throws Exception {
        UUID id = createAccount();
        for (int i = 0; i < PixKeyRegistry.MAX_KEYS_PER_ACCOUNT; i++) {
            mvc.perform(post("/accounts/{id}/pix-keys/random", id)).andExpect(status().isCreated());
        }
        mvc.perform(post("/accounts/{id}/pix-keys/random", id))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("PIX_KEY_LIMIT_REACHED"));
    }

    @Test
    void keyEndpointsRequireExistingAccount() throws Exception {
        // Unknown accounts receive the same 403 as accounts owned by someone else.
        UUID ghost = UUID.randomUUID();
        mvc.perform(get("/accounts/{id}/pix-keys", ghost))
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        registerKey(ghost, "{\"key\": \"x" + tag() + "@nimbo.test\"}")
                .andExpect(status().isForbidden());
        mvc.perform(post("/accounts/{id}/pix-keys/random", ghost))
                .andExpect(status().isForbidden());
    }

    // Recipient lookup.

    @Test
    void lookupShowsOnlyNameTypeAndTypedKey() throws Exception {
        UUID payer = createAccount();
        UUID payee = createAccount();
        String email = "nina." + tag() + "@nimbo.test";
        registerKey(payee, "{\"key\": \"" + email + "\"}");
        String keyId =
                JsonPath.read(
                        mvc.perform(get("/accounts/{id}/pix-keys", payee))
                                .andReturn()
                                .getResponse()
                                .getContentAsString(),
                        "$[0].keyId");
        mvc.perform(post("/accounts/{id}/pix-keys/random", payee));
        String holder = holderName(payee);

        mvc.perform(get("/accounts/{id}/pix/recipient", payer).param("key", email.toUpperCase()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.keyId").value(keyId))
                .andExpect(jsonPath("$.holderName").value(holder))
                .andExpect(jsonPath("$.keyType").value("EMAIL"))
                .andExpect(jsonPath("$.key").value(email))
                .andExpect(
                        content()
                                .string(
                                        org.hamcrest.Matchers.not(
                                                org.hamcrest.Matchers.containsString(
                                                        payee.toString()))))
                .andExpect(jsonPath("$.keys").doesNotExist())
                .andExpect(jsonPath("$.accountId").doesNotExist());
    }

    @Test
    void lookupErrors() throws Exception {
        UUID payer = createAccount();
        String own = "eu." + tag() + "@nimbo.test";
        registerKey(payer, "{\"key\": \"" + own + "\"}");

        mvc.perform(
                        get("/accounts/{id}/pix/recipient", payer)
                                .param("key", "ninguem." + tag() + "@nimbo.test"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PIX_KEY_NOT_FOUND"));
        mvc.perform(get("/accounts/{id}/pix/recipient", payer).param("key", own))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SELF_TRANSFER"));
        mvc.perform(get("/accounts/{id}/pix/recipient", payer).param("key", "11900000083"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("AMBIGUOUS_PIX_KEY"));
        mvc.perform(get("/accounts/{id}/pix/recipient", payer).param("key", "???"))
                .andExpect(jsonPath("$.code").value("INVALID_PIX_KEY"));
        mvc.perform(get("/accounts/{id}/pix/recipient", UUID.randomUUID()).param("key", own))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    void ambiguousLookupResolvesWithType() throws Exception {
        UUID payer = createAccount();
        UUID payee = createAccount();
        String digits = freshAmbiguous();
        registerKey(payee, "{\"key\": \"" + digits + "\", \"type\": \"CPF\"}");

        mvc.perform(
                        get("/accounts/{id}/pix/recipient", payer)
                                .param("key", digits)
                                .param("type", "CPF"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.keyType").value("CPF"));
        // The same digits interpreted as a phone number represent another unregistered key.
        mvc.perform(
                        get("/accounts/{id}/pix/recipient", payer)
                                .param("key", digits)
                                .param("type", "PHONE"))
                .andExpect(status().isNotFound());
    }

    // Transfer by key.

    @Test
    void transfersByEveryKeyTypeAndRecordsBothSides() throws Exception {
        UUID payer = createAccountWith(100_000);
        UUID payee = createAccount();
        String email = "caio." + tag() + "@nimbo.test";
        String cpf = freshCpf();
        String phone = freshPhone();
        registerKey(payee, "{\"key\": \"" + email + "\"}");
        registerKey(payee, "{\"key\": \"" + cpf + "\"}");
        registerKey(payee, "{\"key\": \"" + phone + "\", \"type\": \"PHONE\"}");
        String random =
                JsonPath.read(
                        mvc.perform(post("/accounts/{id}/pix-keys/random", payee))
                                .andReturn()
                                .getResponse()
                                .getContentAsString(),
                        "$.value");
        String payerName = holderName(payer);
        String payeeName = holderName(payee);

        pix(payer, email, null, 1_000, "Almoço de sexta")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("TRANSFER_OUT"))
                .andExpect(jsonPath("$.balanceAfterCents").value(99_000))
                .andExpect(jsonPath("$.counterpartyName").value(payeeName))
                .andExpect(
                        jsonPath("$.counterpartyAccountId")
                                .value(org.hamcrest.Matchers.nullValue()))
                .andExpect(
                        content()
                                .string(
                                        org.hamcrest.Matchers.not(
                                                org.hamcrest.Matchers.containsString(
                                                        payee.toString()))))
                .andExpect(jsonPath("$.pixKeyType").value("EMAIL"))
                .andExpect(jsonPath("$.pixKey").value(email))
                .andExpect(jsonPath("$.description").value("Almoço de sexta"));
        pix(payer, formatCpf(cpf), null, 2_000, null)
                .andExpect(jsonPath("$.pixKeyType").value("CPF"));
        pix(payer, "+55" + phone, null, 3_000, "  ")
                .andExpect(jsonPath("$.pixKeyType").value("PHONE"))
                .andExpect(jsonPath("$.description").doesNotExist());
        pix(payer, random.toUpperCase(), null, 4_000, "Presente")
                .andExpect(jsonPath("$.pixKey").value(random));

        mvc.perform(get("/accounts/{id}/statement", payer))
                .andExpect(jsonPath("$.balanceCents").value(90_000))
                .andExpect(jsonPath("$.transactions", hasSize(5)))
                .andExpect(jsonPath("$.transactions[1].counterpartyName").value(payeeName));
        mvc.perform(get("/accounts/{id}/statement", payee))
                .andExpect(jsonPath("$.holderName").value(payeeName))
                .andExpect(jsonPath("$.balanceCents").value(10_000))
                .andExpect(jsonPath("$.transactions", hasSize(4)))
                .andExpect(jsonPath("$.transactions[0].type").value("TRANSFER_IN"))
                .andExpect(jsonPath("$.transactions[0].counterpartyName").value(payerName))
                .andExpect(
                        jsonPath("$.transactions[0].counterpartyAccountId")
                                .value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.transactions[0].description").value("Almoço de sexta"))
                .andExpect(jsonPath("$.transactions[3].description").value("Presente"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-5", "null"})
    void transferRejectsInvalidAmount(String amount) throws Exception {
        Pair pair = pairWithEmail(1_000);
        postJson(
                        "/accounts/" + pair.payer + "/pix/transfers",
                        "{\"key\": \""
                                + pair.email
                                + "\", \"keyId\": \""
                                + lookupKeyId(pair.payer, pair.email)
                                + "\", \"amountCents\": "
                                + amount
                                + "}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_AMOUNT"));
        assertBalances(pair, 1_000, 0);
    }

    @Test
    void transferRejectsFractionalAmount() throws Exception {
        Pair pair = pairWithEmail(1_000);
        postJson(
                        "/accounts/" + pair.payer + "/pix/transfers",
                        "{\"key\": \""
                                + pair.email
                                + "\", \"keyId\": \""
                                + lookupKeyId(pair.payer, pair.email)
                                + "\", \"amountCents\": 10.5}")
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
        assertBalances(pair, 1_000, 0);
    }

    @Test
    void transferRejectsInsufficientFundsAtomically() throws Exception {
        Pair pair = pairWithEmail(1_000);
        pix(pair.payer, pair.email, null, 1_001, "caro demais")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_FUNDS"));
        assertBalances(pair, 1_000, 0);
        mvc.perform(get("/accounts/{id}/statement", pair.payee))
                .andExpect(jsonPath("$.transactions", hasSize(0)));
    }

    @Test
    void transferRejectsUnknownKeySelfAndBadDescription() throws Exception {
        Pair pair = pairWithEmail(1_000);
        String own = "proprio." + tag() + "@nimbo.test";
        String ownKeyId =
                JsonPath.read(
                        registerKey(pair.payer, "{\"key\": \"" + own + "\"}")
                                .andReturn()
                                .getResponse()
                                .getContentAsString(),
                        "$.keyId");

        // Without a registration to compare, the key is treated as changed since lookup.
        pixWithKeyId(
                        pair.payer,
                        "ninguem." + tag() + "@nimbo.test",
                        UUID.randomUUID().toString(),
                        100)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PIX_KEY_CHANGED"));
        pixWithKeyId(pair.payer, own, ownKeyId, 100)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SELF_TRANSFER"));
        pix(
                        pair.payer,
                        pair.email,
                        null,
                        100,
                        "x".repeat(PixDescription.MAX_DESCRIPTION_LENGTH + 1))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_DESCRIPTION"));
        pix(pair.payer, pair.email, null, 100, "linha\\nquebrada")
                .andExpect(jsonPath("$.code").value("INVALID_DESCRIPTION"));
        pixWithKeyId(UUID.randomUUID(), pair.email, lookupKeyId(pair.payer, pair.email), 100)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        assertBalances(pair, 1_000, 0);

        // A description exactly at the length limit is accepted.
        pix(pair.payer, pair.email, null, 100, "y".repeat(PixDescription.MAX_DESCRIPTION_LENGTH))
                .andExpect(status().isOk());
    }

    @Test
    void transferRequiresTheLookedUpKeyId() throws Exception {
        Pair pair = pairWithEmail(1_000);
        pixWithKeyId(pair.payer, pair.email, null, 100)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PIX_KEY_ID_REQUIRED"));
        pixWithKeyId(pair.payer, pair.email, "nao-e-uuid", 100)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
        // Another keyId belonging to the same holder is also rejected.
        String otherKeyId =
                JsonPath.read(
                        mvc.perform(post("/accounts/{id}/pix-keys/random", pair.payee))
                                .andReturn()
                                .getResponse()
                                .getContentAsString(),
                        "$.keyId");
        pixWithKeyId(pair.payer, pair.email, otherKeyId, 100)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PIX_KEY_CHANGED"));
        assertUntouched(pair);
    }

    @Test
    void removedKeyNoLongerReceives() throws Exception {
        Pair pair = pairWithEmail(1_000);
        String lookedUp = lookupKeyId(pair.payer, pair.email);
        removeOnlyKey(pair.payee);

        pixWithKeyId(pair.payer, pair.email, lookedUp, 100)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PIX_KEY_CHANGED"));
        assertUntouched(pair);
    }

    @Test
    void keyRegisteredAgainByAnotherAccountNeedsNewLookup() throws Exception {
        Pair pair = pairWithEmail(1_000);
        UUID other = createAccount();
        String lookedUp = lookupKeyId(pair.payer, pair.email);
        removeOnlyKey(pair.payee);
        registerKey(other, "{\"key\": \"" + pair.email + "\"}").andExpect(status().isCreated());

        pixWithKeyId(pair.payer, pair.email, lookedUp, 100)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PIX_KEY_CHANGED"));
        assertUntouched(pair);
        mvc.perform(get("/accounts/{id}/statement", other))
                .andExpect(jsonPath("$.balanceCents").value(0))
                .andExpect(jsonPath("$.transactions", hasSize(0)));

        // A new lookup returns the new holder and a different keyId.
        mvc.perform(get("/accounts/{id}/pix/recipient", pair.payer).param("key", pair.email))
                .andExpect(jsonPath("$.holderName").value(holderName(other)))
                .andExpect(jsonPath("$.keyId").value(org.hamcrest.Matchers.not(lookedUp)));
        pix(pair.payer, pair.email, null, 100, null).andExpect(status().isOk());
        mvc.perform(get("/accounts/{id}", other)).andExpect(content().string("100"));
    }

    @Test
    void keyRegisteredAgainBySameAccountAlsoNeedsNewLookup() throws Exception {
        Pair pair = pairWithEmail(1_000);
        String lookedUp = lookupKeyId(pair.payer, pair.email);
        removeOnlyKey(pair.payee);
        registerKey(pair.payee, "{\"key\": \"" + pair.email + "\"}")
                .andExpect(status().isCreated());

        pixWithKeyId(pair.payer, pair.email, lookedUp, 100)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PIX_KEY_CHANGED"));
        assertUntouched(pair);

        pix(pair.payer, pair.email, null, 100, null).andExpect(status().isOk());
        assertBalances(pair, 900, 100);
    }

    @Test
    void demoRecipientCanReceiveRightAway() throws Exception {
        String body =
                mvc.perform(post("/pix/demo-recipients"))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.holderName").isString())
                        .andExpect(jsonPath("$.keys", hasSize(2)))
                        .andExpect(jsonPath("$.keys[0].type").value("EMAIL"))
                        .andExpect(
                                jsonPath(
                                        "$.keys[0].value",
                                        matchesPattern("[a-z0-9.]+\\.\\d{4}@nimbo\\.test")))
                        .andExpect(jsonPath("$.keys[1].type").value("RANDOM"))
                        .andExpect(jsonPath("$.accountId").doesNotExist())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        String email = JsonPath.read(body, "$.keys[0].value");
        String name = JsonPath.read(body, "$.holderName");

        UUID payer = createAccountWith(500);
        mvc.perform(get("/accounts/{id}/pix/recipient", payer).param("key", email))
                .andExpect(jsonPath("$.holderName").value(name));
        pix(payer, email, PixKeyType.EMAIL, 500, "Teste")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balanceAfterCents").value(0));
    }

    @Test
    void createdAccountsGetFictitiousNameAndLegacyResponseStays() throws Exception {
        // The fictitious name now comes from registration; the old route returns 410 without
        // creating an account.
        mvc.perform(post("/accounts"))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("ACCOUNT_CREATION_MOVED"));
        UUID id = TestUsers.register(mvc, TestUsers.freshEmail("nome"), "Íris Neblina").accountId();
        mvc.perform(get("/accounts/{id}/statement", id))
                .andExpect(jsonPath("$.holderName").value("Íris Neblina"))
                .andExpect(jsonPath("$.holderName", matchesPattern("\\p{L}+ \\p{L}+")));
    }

    // Test helpers.

    private record Pair(UUID payer, UUID payee, String email) {}

    private Pair pairWithEmail(int payerCents) throws Exception {
        UUID payer = createAccountWith(payerCents);
        UUID payee = createAccount();
        String email = "par." + tag() + "@nimbo.test";
        registerKey(payee, "{\"key\": \"" + email + "\"}").andExpect(status().isCreated());
        return new Pair(payer, payee, email);
    }

    private void assertBalances(Pair pair, int payer, int payee) throws Exception {
        mvc.perform(get("/accounts/{id}", pair.payer))
                .andExpect(content().string(Integer.toString(payer)));
        mvc.perform(get("/accounts/{id}", pair.payee))
                .andExpect(content().string(Integer.toString(payee)));
    }

    // Balances and statements remain unchanged: only the sender's opening credit, nothing for the
    // recipient.
    private void assertUntouched(Pair pair) throws Exception {
        assertBalances(pair, 1_000, 0);
        mvc.perform(get("/accounts/{id}/statement", pair.payer))
                .andExpect(jsonPath("$.transactions", hasSize(1)));
        mvc.perform(get("/accounts/{id}/statement", pair.payee))
                .andExpect(jsonPath("$.transactions", hasSize(0)));
    }

    private void removeOnlyKey(UUID account) throws Exception {
        String keyId =
                JsonPath.read(
                        mvc.perform(get("/accounts/{id}/pix-keys", account))
                                .andReturn()
                                .getResponse()
                                .getContentAsString(),
                        "$[0].keyId");
        mvc.perform(delete("/accounts/{id}/pix-keys/{keyId}", account, keyId))
                .andExpect(status().isNoContent());
    }

    private String lookupKeyId(UUID payer, String key) throws Exception {
        return lookupKeyId(payer, key, null);
    }

    private String lookupKeyId(UUID payer, String key, PixKeyType type) throws Exception {
        var request = get("/accounts/{id}/pix/recipient", payer).param("key", key);
        if (type != null) {
            request.param("type", type.name());
        }
        return JsonPath.read(
                mvc.perform(request)
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(),
                "$.keyId");
    }

    // Follow the app's flow: look up the recipient and send Pix with the returned keyId.
    private ResultActions pix(
            UUID payer, String key, PixKeyType type, int cents, String description)
            throws Exception {
        return pixWithKeyId(payer, key, type, lookupKeyId(payer, key, type), cents, description);
    }

    private ResultActions pixWithKeyId(UUID payer, String key, String keyId, int cents)
            throws Exception {
        return pixWithKeyId(payer, key, null, keyId, cents, null);
    }

    private ResultActions pixWithKeyId(
            UUID payer, String key, PixKeyType type, String keyId, int cents, String description)
            throws Exception {
        String json =
                "{\"key\": \""
                        + key
                        + "\", \"amountCents\": "
                        + cents
                        + (type == null ? "" : ", \"keyType\": \"" + type + "\"")
                        + (keyId == null ? "" : ", \"keyId\": \"" + keyId + "\"")
                        + (description == null ? "" : ", \"description\": \"" + description + "\"")
                        + "}";
        return postJson("/accounts/" + payer + "/pix/transfers", json);
    }

    private ResultActions registerKey(UUID id, String json) throws Exception {
        return postJson("/accounts/" + id + "/pix-keys", json);
    }

    private String holderName(UUID id) throws Exception {
        return JsonPath.read(
                mvc.perform(get("/accounts/{id}/statement", id))
                        .andReturn()
                        .getResponse()
                        .getContentAsString(),
                "$.holderName");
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

    // Pix goes through real confirmation with a test PIN and a token bound to the same operation.
    private ResultActions postJson(String path, String json) throws Exception {
        return TestAuth.postAuthorized(mvc, path, json);
    }

    private static String tag() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    // Generate fresh synthetic values for every test to avoid collisions in the shared registry.

    private static String freshCpf() {
        while (true) {
            String base =
                    String.format(
                            "%09d",
                            java.util.concurrent.ThreadLocalRandom.current()
                                    .nextInt(1_000_000_000));
            String cpf = withCheckDigits(base);
            if (PixKeys.detect(cpf).equals(java.util.List.of(PixKeyType.CPF))) {
                return cpf;
            }
        }
    }

    private static String freshPhone() {
        while (true) {
            String phone =
                    "119"
                            + String.format(
                                    "%08d",
                                    java.util.concurrent.ThreadLocalRandom.current()
                                            .nextInt(100_000_000));
            if (PixKeys.detect(phone).equals(java.util.List.of(PixKeyType.PHONE))) {
                return phone;
            }
        }
    }

    private static String freshAmbiguous() {
        while (true) {
            String base =
                    "119"
                            + String.format(
                                    "%06d",
                                    java.util.concurrent.ThreadLocalRandom.current()
                                            .nextInt(1_000_000));
            String digits = withCheckDigits(base);
            if (PixKeys.detect(digits).size() == 2) {
                return digits;
            }
        }
    }

    private static String withCheckDigits(String nine) {
        String ten = nine + checkDigit(nine);
        return ten + checkDigit(ten);
    }

    private static int checkDigit(String digits) {
        int sum = 0;
        for (int i = 0; i < digits.length(); i++) {
            sum += (digits.charAt(i) - '0') * (digits.length() + 1 - i);
        }
        int rest = (sum * 10) % 11;
        return rest == 10 ? 0 : rest;
    }

    private static String formatCpf(String cpf) {
        return cpf.substring(0, 3)
                + "."
                + cpf.substring(3, 6)
                + "."
                + cpf.substring(6, 9)
                + "-"
                + cpf.substring(9);
    }
}
