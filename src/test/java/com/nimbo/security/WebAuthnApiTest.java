package com.nimbo.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.nimbo.auth.TestUsers;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.context.WebApplicationContext;

import java.time.Duration;
import java.util.UUID;

// End-to-end WebAuthn through the API with a software authenticator that creates actual signatures.
// Verifies the server's Yubico checks: challenge, origin, RP ID, UV, signature, counter,
// credential owner, and movement binding. Does not test physical biometrics.
@SpringBootTest
@Import(WebAuthnApiTest.ClockConfig.class)
class WebAuthnApiTest {

    static final String PIN = TestAuth.PIN;
    static final ObjectMapper JSON = new ObjectMapper();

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

    // Device registration.

    @Test
    void registrationNeedsAConfiguredAndCorrectPin() throws Exception {
        UUID id = createAccount();
        postJson(
                        "/accounts/" + id + "/security/webauthn/registration-options",
                        "{\"pin\": \"" + PIN + "\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PIN_NOT_CONFIGURED"));
        createPin(id);
        postJson(
                        "/accounts/" + id + "/security/webauthn/registration-options",
                        "{\"pin\": \"975310\"}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PIN_INCORRECT"));
        postJson("/accounts/" + id + "/security/webauthn/registration-options", "{}")
                .andExpect(jsonPath("$.code").value("INVALID_PIN_FORMAT"));
    }

    @Test
    void registrationOptionsAskForAPlatformAuthenticatorWithUserVerification() throws Exception {
        UUID id = createAccount();
        createPin(id);
        JsonNode options = registrationOptions(id);
        JsonNode publicKey = options.get("publicKey");
        assertThat(options.get("requestId").asText()).hasSizeGreaterThan(20);
        assertThat(publicKey.at("/rp/id").asText()).isEqualTo("localhost");
        assertThat(publicKey.at("/authenticatorSelection/userVerification").asText())
                .isEqualTo("required");
        assertThat(publicKey.at("/authenticatorSelection/authenticatorAttachment").asText())
                .isEqualTo("platform");
        assertThat(publicKey.at("/user/name").asText()).isEqualTo(id.toString());
        assertThat(publicKey.get("challenge").asText()).hasSizeGreaterThanOrEqualTo(43);
        assertThat(options.toString()).doesNotContain(PIN);
    }

    @Test
    void registersTheDeviceAndAuthorizesOnlyTheConfirmedMovement() throws Exception {
        UUID id = createAccountWith(1_000);
        createPin(id);
        SoftwareAuthenticator device = register(id);

        mvc.perform(get("/accounts/{id}/security", id))
                .andExpect(jsonPath("$.device.credentials", hasSize(1)))
                .andExpect(
                        jsonPath("$.device.credentials[0].credentialId")
                                .value(device.credentialIdB64()));

        JsonNode options = assertionOptions(id, TestAuth.withdrawal(100));
        assertThat(options.at("/publicKey/userVerification").asText()).isEqualTo("required");
        assertThat(options.at("/publicKey/allowCredentials/0/id").asText())
                .isEqualTo(device.credentialIdB64());

        String body =
                finishAssertion(id, options, device.assert_(options.get("publicKey")))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.method").value("WEBAUTHN"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        String token = JSON.readTree(body).get("token").asText();

        // The token authorizes only the BRL 1.00 withdrawal requested in the options, not another
        // amount.
        TestAuth.postWithToken(
                        mvc, "/accounts/" + id + "/withdrawals", "{\"amountCents\": 900}", token)
                .andExpect(jsonPath("$.code").value("AUTHORIZATION_MISMATCH"));
        assertBalance(id, 1_000);

        JsonNode again = assertionOptions(id, TestAuth.withdrawal(100));
        String second =
                JSON.readTree(
                                finishAssertion(id, again, device.assert_(again.get("publicKey")))
                                        .andReturn()
                                        .getResponse()
                                        .getContentAsString())
                        .get("token")
                        .asText();
        TestAuth.postWithToken(
                        mvc, "/accounts/" + id + "/withdrawals", "{\"amountCents\": 100}", second)
                .andExpect(status().isOk());
        assertBalance(id, 900);
    }

    @Test
    void challengeIsSingleUse() throws Exception {
        UUID id = createAccount();
        createPin(id);
        SoftwareAuthenticator device = register(id);
        JsonNode options = assertionOptions(id, TestAuth.withdrawal(100));
        ObjectNode response = device.assert_(options.get("publicKey"));
        finishAssertion(id, options, response).andExpect(status().isCreated());
        finishAssertion(id, options, response)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("WEBAUTHN_CHALLENGE_INVALID"));
    }

    @Test
    void registrationChallengeIsSingleUseAndCredentialNeverChangesOwner() throws Exception {
        UUID alice = createAccount();
        UUID bob = createAccount();
        createPin(alice);
        createPin(bob);
        SoftwareAuthenticator device = new SoftwareAuthenticator();
        JsonNode options = registrationOptions(alice);
        ObjectNode response = device.register(options.get("publicKey"));
        finishRegistration(alice, options, response).andExpect(status().isCreated());
        finishRegistration(alice, options, response)
                .andExpect(jsonPath("$.code").value("WEBAUTHN_CHALLENGE_INVALID"));

        // The same credential ID cannot be registered by another account.
        JsonNode bobOptions = registrationOptions(bob);
        finishRegistration(bob, bobOptions, device.register(bobOptions.get("publicKey")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("WEBAUTHN_FAILED"));
    }

    @Test
    void expiredChallengeIsRejected() throws Exception {
        UUID id = createAccount();
        createPin(id);
        SoftwareAuthenticator device = register(id);
        JsonNode options = assertionOptions(id, TestAuth.withdrawal(100));
        clock.advance(Duration.ofMinutes(2));
        finishAssertion(id, options, device.assert_(options.get("publicKey")))
                .andExpect(jsonPath("$.code").value("WEBAUTHN_CHALLENGE_INVALID"));
    }

    @Test
    void rejectsWrongOriginOrRelyingParty() throws Exception {
        UUID id = createAccount();
        createPin(id);
        SoftwareAuthenticator device = register(id);

        for (String origin :
                new String[] {
                    "http://127.0.0.1:5173",
                    "http://localhost:5175",
                    "https://localhost:5173",
                    "http://evil.localhost:5173"
                }) {
            device.origin = origin;
            expectFailure(id, device);
        }
        device.origin = "http://localhost:5173";
        device.rpId = "127.0.0.1";
        expectFailure(id, device);
    }

    @Test
    void rejectsMissingUserVerification() throws Exception {
        UUID id = createAccount();
        createPin(id);
        SoftwareAuthenticator device = register(id);
        device.flags = SoftwareAuthenticator.UP;
        expectFailure(id, device);

        SoftwareAuthenticator noUv = new SoftwareAuthenticator();
        noUv.flags = SoftwareAuthenticator.UP;
        JsonNode options = registrationOptions(id);
        finishRegistration(id, options, noUv.register(options.get("publicKey")))
                .andExpect(jsonPath("$.code").value("WEBAUTHN_FAILED"));
    }

    @Test
    void rejectsSignatureFromAnotherKeyAndWrongChallenge() throws Exception {
        UUID id = createAccount();
        createPin(id);
        SoftwareAuthenticator device = register(id);

        // Same credential ID, different private key.
        SoftwareAuthenticator impostor = new SoftwareAuthenticator();
        System.arraycopy(
                device.credentialId, 0, impostor.credentialId, 0, device.credentialId.length);
        impostor.userHandle = device.userHandle;
        JsonNode options = assertionOptions(id, TestAuth.withdrawal(100));
        finishAssertion(id, options, impostor.assertWithCounter(options.get("publicKey"), 50))
                .andExpect(jsonPath("$.code").value("WEBAUTHN_FAILED"));

        // Valid signature for one challenge submitted for another.
        JsonNode first = assertionOptions(id, TestAuth.withdrawal(100));
        JsonNode second = assertionOptions(id, TestAuth.withdrawal(100));
        finishAssertion(id, second, device.assert_(first.get("publicKey")))
                .andExpect(jsonPath("$.code").value("WEBAUTHN_FAILED"));
    }

    @Test
    void rejectsSignatureCounterThatDoesNotIncrease() throws Exception {
        UUID id = createAccount();
        createPin(id);
        SoftwareAuthenticator device = register(id);
        JsonNode options = assertionOptions(id, TestAuth.withdrawal(100));
        finishAssertion(id, options, device.assertWithCounter(options.get("publicKey"), 5))
                .andExpect(status().isCreated());
        JsonNode cloned = assertionOptions(id, TestAuth.withdrawal(100));
        finishAssertion(id, cloned, device.assertWithCounter(cloned.get("publicKey"), 5))
                .andExpect(jsonPath("$.code").value("WEBAUTHN_FAILED"));
        JsonNode older = assertionOptions(id, TestAuth.withdrawal(100));
        finishAssertion(id, older, device.assertWithCounter(older.get("publicKey"), 3))
                .andExpect(jsonPath("$.code").value("WEBAUTHN_FAILED"));
    }

    @Test
    void deviceOfAnotherAccountCannotAuthorize() throws Exception {
        UUID alice = createAccountWith(1_000);
        UUID bob = createAccount();
        createPin(alice);
        createPin(bob);
        register(alice);
        SoftwareAuthenticator bobsDevice = register(bob);

        JsonNode options = assertionOptions(alice, TestAuth.withdrawal(100));
        finishAssertion(alice, options, bobsDevice.assert_(options.get("publicKey")))
                .andExpect(jsonPath("$.code").value("WEBAUTHN_FAILED"));
        // Even responding to Alice's challenge through Bob's route must fail.
        finishAssertion(bob, options, bobsDevice.assert_(options.get("publicKey")))
                .andExpect(jsonPath("$.code").value("WEBAUTHN_CHALLENGE_INVALID"));
        assertBalance(alice, 1_000);
    }

    @Test
    void clientCannotJustClaimSuccess() throws Exception {
        UUID id = createAccount();
        createPin(id);
        register(id);
        JsonNode options = assertionOptions(id, TestAuth.withdrawal(100));
        postJson(
                        "/accounts/" + id + "/security/webauthn/authorizations",
                        "{\"requestId\": \""
                                + options.get("requestId").asText()
                                + "\", \"credential\": {\"verified\": true}}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("WEBAUTHN_FAILED"));
        postJson("/accounts/" + id + "/security/webauthn/authorizations", "{\"verified\": true}")
                .andExpect(jsonPath("$.code").value("WEBAUTHN_CHALLENGE_INVALID"));
    }

    @Test
    void assertionNeedsARegisteredDeviceAndValidOperation() throws Exception {
        UUID id = createAccount();
        createPin(id);
        postJson(
                        "/accounts/" + id + "/security/webauthn/authentication-options",
                        "{\"operation\": " + TestAuth.withdrawal(100) + "}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WEBAUTHN_NOT_REGISTERED"));
        register(id);
        postJson(
                        "/accounts/" + id + "/security/webauthn/authentication-options",
                        "{\"operation\": " + TestAuth.withdrawal(-1) + "}")
                .andExpect(jsonPath("$.code").value("INVALID_AMOUNT"));
    }

    @Test
    void removingTheDeviceNeedsThePin() throws Exception {
        UUID id = createAccount();
        createPin(id);
        SoftwareAuthenticator device = register(id);
        String removal = "/accounts/" + id + "/security/webauthn/credentials/removal";
        postJson(
                        removal,
                        "{\"credentialId\": \""
                                + device.credentialIdB64()
                                + "\", \"pin\": \"975310\"}")
                .andExpect(jsonPath("$.code").value("PIN_INCORRECT"));
        postJson(removal, "{\"credentialId\": \"nao-existe\", \"pin\": \"" + PIN + "\"}")
                .andExpect(status().isNotFound());
        postJson(
                        removal,
                        "{\"credentialId\": \""
                                + device.credentialIdB64()
                                + "\", \"pin\": \""
                                + PIN
                                + "\"}")
                .andExpect(status().isNoContent());
        postJson(
                        "/accounts/" + id + "/security/webauthn/authentication-options",
                        "{\"operation\": " + TestAuth.withdrawal(100) + "}")
                .andExpect(jsonPath("$.code").value("WEBAUTHN_NOT_REGISTERED"));
    }

    // Test helpers.

    private void expectFailure(UUID id, SoftwareAuthenticator device) throws Exception {
        JsonNode options = assertionOptions(id, TestAuth.withdrawal(100));
        finishAssertion(
                        id,
                        options,
                        device.assertWithCounter(options.get("publicKey"), device.counter + 100))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("WEBAUTHN_FAILED"))
                .andExpect(jsonPath("$.token").doesNotExist());
    }

    private SoftwareAuthenticator register(UUID id) throws Exception {
        SoftwareAuthenticator device = new SoftwareAuthenticator();
        JsonNode options = registrationOptions(id);
        finishRegistration(id, options, device.register(options.get("publicKey")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.credentialId").value(device.credentialIdB64()));
        return device;
    }

    private JsonNode registrationOptions(UUID id) throws Exception {
        return JSON.readTree(
                postJson(
                                "/accounts/" + id + "/security/webauthn/registration-options",
                                "{\"pin\": \"" + PIN + "\"}")
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString());
    }

    private ResultActions finishRegistration(UUID id, JsonNode options, ObjectNode credential)
            throws Exception {
        ObjectNode body =
                JSON.createObjectNode().put("requestId", options.get("requestId").asText());
        body.set("credential", credential);
        return postJson("/accounts/" + id + "/security/webauthn/registrations", body.toString());
    }

    private JsonNode assertionOptions(UUID id, String operation) throws Exception {
        return JSON.readTree(
                postJson(
                                "/accounts/" + id + "/security/webauthn/authentication-options",
                                "{\"operation\": " + operation + "}")
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString());
    }

    private ResultActions finishAssertion(UUID id, JsonNode options, ObjectNode credential)
            throws Exception {
        ObjectNode body =
                JSON.createObjectNode().put("requestId", options.get("requestId").asText());
        body.set("credential", credential);
        return postJson("/accounts/" + id + "/security/webauthn/authorizations", body.toString());
    }

    private void createPin(UUID id) throws Exception {
        postJson(
                        "/accounts/" + id + "/security/pin",
                        "{\"pin\": \"" + PIN + "\", \"pinConfirmation\": \"" + PIN + "\"}")
                .andExpect(status().isCreated());
    }

    private ResultActions postJson(String path, String json) throws Exception {
        return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private void assertBalance(UUID id, int cents) throws Exception {
        mvc.perform(get("/accounts/{id}", id)).andExpect(content().string(Integer.toString(cents)));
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
}
