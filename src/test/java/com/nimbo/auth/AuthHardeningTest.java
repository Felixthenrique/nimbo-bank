package com.nimbo.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.nimbo.security.MovementAuthorizations;
import com.nimbo.security.SoftwareAuthenticator;
import com.nimbo.security.TestAuth;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Login security review: unlisted routes, malformed paths, concurrent sign-in attempts, and
 * movement tokens or challenges used in a different session or after logout.
 */
@SpringBootTest
@ExtendWith(OutputCaptureExtension.class)
class AuthHardeningTest {

    static final ObjectMapper JSON = new ObjectMapper();
    static final String PIN = TestAuth.PIN;

    @Autowired WebApplicationContext context;

    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    // Routes.

    @Test
    void onlyListedRoutesAndMethodsAreReachable() throws Exception {
        TestUsers.Owner owner = TestUsers.register(mvc);
        deposit(owner, 4242);
        String own = "/accounts/" + owner.accountId();
        MockHttpSession anonymous = new MockHttpSession();

        // Unknown route: 401 for anonymous callers and 403 for authenticated callers, before MVC
        // handling.
        mvc.perform(get("/nada").session(anonymous)).andExpect(status().isUnauthorized());
        mvc.perform(get("/nada").with(owner.auth()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(get("/accounts").with(owner.auth())).andExpect(status().isForbidden());
        mvc.perform(get("/transfers").with(owner.auth())).andExpect(status().isForbidden());
        mvc.perform(get("/auth/register").with(owner.auth())).andExpect(status().isForbidden());

        // Even on an owned account, trailing slashes, unsupported methods, and unknown subroutes
        // are denied.
        for (var attempt :
                List.of(
                        request(HttpMethod.GET, URI.create(own + "/")),
                        request(HttpMethod.GET, URI.create(own + "/statement/")),
                        request(HttpMethod.PATCH, URI.create(own)),
                        request(HttpMethod.DELETE, URI.create(own)),
                        request(HttpMethod.GET, URI.create(own + "/deposits")),
                        request(HttpMethod.GET, URI.create(own + "/qualquer-coisa")),
                        request(HttpMethod.GET, URI.create("/accounts/not-a-uuid/statement")))) {
            String body =
                    mvc.perform(attempt.with(owner.auth()))
                            .andExpect(status().isForbidden())
                            .andReturn()
                            .getResponse()
                            .getContentAsString();
            assertThat(body).doesNotContain("4242");
        }
        // Allowlisted routes continue to work.
        mvc.perform(get(own).with(owner.auth())).andExpect(content().string("4242"));
    }

    @Test
    void malformedPathsAreRejectedBeforeAnyHandler() throws Exception {
        TestUsers.Owner owner = TestUsers.register(mvc);
        TestUsers.Owner victim = TestUsers.register(mvc);
        deposit(victim, 777);
        String own = "/accounts/" + owner.accountId();
        String victimPath = "/accounts/" + victim.accountId();

        // Encoded slashes, dot-dot, duplicate slashes, and ;jsessionid are rejected by the Spring
        // Security firewall (400).
        for (String path :
                List.of(
                        own + "/..%2F" + victim.accountId() + "/statement",
                        own + "/../" + victim.accountId() + "/statement",
                        own + "%2Fstatement",
                        "/" + own + "/statement",
                        victimPath + ";jsessionid=abc/statement",
                        own + "/statement%00")) {
            MockHttpServletResponse response =
                    mvc.perform(get(URI.create(path)).with(owner.auth())).andReturn().getResponse();
            assertThat(response.getStatus()).as(path).isIn(400, 403);
            assertThat(response.getContentAsString()).as(path).doesNotContain("777");
        }
    }

    // Concurrent login attempts.

    @Test
    void parallelWrongPasswordsNeverExceedTheLimit() throws Exception {
        String email = TestUsers.freshEmail("paralelo");
        TestUsers.register(mvc, email, "Luna Brisa");
        int attempts = 20;
        List<TestUsers.Csrf> tokens = new ArrayList<>();
        List<MockHttpSession> sessions = new ArrayList<>();
        for (int i = 0; i < attempts; i++) {
            MockHttpSession session = new MockHttpSession();
            sessions.add(session);
            tokens.add(TestUsers.csrf(mvc, session));
        }
        ExecutorService pool = Executors.newFixedThreadPool(attempts);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < attempts; i++) {
            int n = i;
            results.add(
                    pool.submit(
                            () -> {
                                start.await();
                                return login(
                                                sessions.get(n),
                                                tokens.get(n),
                                                email,
                                                "senha-errada-" + n)
                                        .andReturn()
                                        .getResponse()
                                        .getStatus();
                            }));
        }
        start.countDown();
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> result : results) {
            statuses.add(result.get());
        }
        pool.shutdown();

        // Only five attempts reach BCrypt; all remaining attempts are blocked even when they arrive
        // together.
        assertThat(statuses).filteredOn(s -> s == 401).hasSize(5);
        assertThat(statuses).filteredOn(s -> s == 429).hasSize(attempts - 5);
        MockHttpSession session = new MockHttpSession();
        assertThat(
                        login(session, TestUsers.csrf(mvc, session), email, TestUsers.PASSWORD)
                                .andReturn()
                                .getResponse()
                                .getStatus())
                .isEqualTo(429);
    }

    // Movement authorization tokens bound to the session.

    @Test
    void movementTokenOnlyWorksInTheSessionThatConfirmedIt(CapturedOutput output) throws Exception {
        TestUsers.Owner first = TestUsers.register(mvc);
        deposit(first, 1_000);
        createPin(first);
        String token = authorize(first, TestAuth.withdrawal(100));

        // The same owner in another session (another browser) is rejected and the token is
        // consumed.
        TestUsers.Owner second = TestUsers.login(mvc, first.email(), TestUsers.PASSWORD);
        withdraw(second, token)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTHORIZATION_INVALID"));
        withdraw(first, token).andExpect(jsonPath("$.code").value("AUTHORIZATION_ALREADY_USED"));

        // A token requested before logout is invalid in a new session.
        String beforeLogout = authorize(first, TestAuth.withdrawal(100));
        mvc.perform(post("/auth/logout").with(first.auth())).andExpect(status().isNoContent());
        // After session termination, the old CSRF token fails first (403); with a fresh token,
        // authentication is missing (401).
        withdraw(first, beforeLogout)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));
        MockHttpSession anonymous = new MockHttpSession();
        TestUsers.Csrf anonymousCsrf = TestUsers.csrf(mvc, anonymous);
        mvc.perform(
                        post("/accounts/{id}/withdrawals", first.accountId())
                                .session(anonymous)
                                .header(anonymousCsrf.header(), anonymousCsrf.token())
                                .header(MovementAuthorizations.HEADER, beforeLogout)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"amountCents\": 100}"))
                .andExpect(status().isUnauthorized());
        TestUsers.Owner third = TestUsers.login(mvc, first.email(), TestUsers.PASSWORD);
        withdraw(third, beforeLogout).andExpect(jsonPath("$.code").value("AUTHORIZATION_INVALID"));

        // Signing in again within the same browser session also invalidates earlier requests.
        String beforeRelogin = authorize(third, TestAuth.withdrawal(100));
        TestUsers.Csrf csrf = TestUsers.csrf(mvc, third.session());
        login(third.session(), csrf, first.email(), TestUsers.PASSWORD).andExpect(status().isOk());
        TestUsers.Csrf fresh = TestUsers.csrf(mvc, third.session());
        mvc.perform(
                        post("/accounts/{id}/withdrawals", first.accountId())
                                .session(third.session())
                                .header(fresh.header(), fresh.token())
                                .header(MovementAuthorizations.HEADER, beforeRelogin)
                                .header("Idempotency-Key", java.util.UUID.randomUUID().toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"amountCents\": 100}"))
                .andExpect(jsonPath("$.code").value("AUTHORIZATION_INVALID"));

        // The normal flow works in the correct session.
        withdraw(second, authorize(second, TestAuth.withdrawal(100))).andExpect(status().isOk());
        mvc.perform(get("/accounts/{id}", first.accountId()).with(second.auth()))
                .andExpect(content().string("900"));
        // Tokens, passwords, and CSRF tokens do not appear in logs.
        assertThat(output.getAll())
                .doesNotContain(token)
                .doesNotContain(beforeLogout)
                .doesNotContain(beforeRelogin)
                .doesNotContain(TestUsers.PASSWORD)
                .doesNotContain(first.csrfToken());
    }

    @Test
    void webAuthnChallengesAreBoundToTheirSession() throws Exception {
        TestUsers.Owner first = TestUsers.register(mvc);
        deposit(first, 1_000);
        createPin(first);
        TestUsers.Owner second = TestUsers.login(mvc, first.email(), TestUsers.PASSWORD);
        String base = "/accounts/" + first.accountId() + "/security/webauthn";
        SoftwareAuthenticator device = new SoftwareAuthenticator();

        // Registration started in one session and completed in another: the challenge is invalid
        // and consumed.
        JsonNode registration =
                json(postJson(first, base + "/registration-options", "{\"pin\": \"" + PIN + "\"}"));
        ObjectNode attestation = device.register(registration.get("publicKey"));
        postJson(second, base + "/registrations", credentialBody(registration, attestation))
                .andExpect(jsonPath("$.code").value("WEBAUTHN_CHALLENGE_INVALID"));
        postJson(first, base + "/registrations", credentialBody(registration, attestation))
                .andExpect(jsonPath("$.code").value("WEBAUTHN_CHALLENGE_INVALID"));

        // Registration works normally in the same session.
        JsonNode again =
                json(postJson(first, base + "/registration-options", "{\"pin\": \"" + PIN + "\"}"));
        postJson(
                        first,
                        base + "/registrations",
                        credentialBody(again, device.register(again.get("publicKey"))))
                .andExpect(status().isCreated());

        // Withdrawal confirmation: challenge from one session, response sent from another.
        String operation = "{\"operation\": " + TestAuth.withdrawal(100) + "}";
        JsonNode assertion = json(postJson(first, base + "/authentication-options", operation));
        postJson(
                        second,
                        base + "/authorizations",
                        credentialBody(assertion, device.assert_(assertion.get("publicKey"))))
                .andExpect(jsonPath("$.code").value("WEBAUTHN_CHALLENGE_INVALID"));

        JsonNode good = json(postJson(second, base + "/authentication-options", operation));
        String deviceToken =
                JSON.readTree(
                                postJson(
                                                second,
                                                base + "/authorizations",
                                                credentialBody(
                                                        good,
                                                        device.assert_(good.get("publicKey"))))
                                        .andExpect(status().isCreated())
                                        .andReturn()
                                        .getResponse()
                                        .getContentAsString())
                        .get("token")
                        .asText();
        // The device-issued authorization is also bound to the confirming session.
        withdraw(first, deviceToken).andExpect(jsonPath("$.code").value("AUTHORIZATION_INVALID"));
        mvc.perform(get("/accounts/{id}", first.accountId()).with(first.auth()))
                .andExpect(content().string("1000"));
    }

    // Test helpers.

    private void deposit(TestUsers.Owner owner, int cents) throws Exception {
        postJson(
                        owner,
                        "/accounts/" + owner.accountId() + "/deposits",
                        "{\"amountCents\": " + cents + "}")
                .andExpect(status().isOk());
    }

    private void createPin(TestUsers.Owner owner) throws Exception {
        postJson(
                        owner,
                        "/accounts/" + owner.accountId() + "/security/pin",
                        "{\"pin\": \"" + PIN + "\", \"pinConfirmation\": \"" + PIN + "\"}")
                .andExpect(status().isCreated());
    }

    private String authorize(TestUsers.Owner owner, String operation) throws Exception {
        String body =
                postJson(
                                owner,
                                "/accounts/" + owner.accountId() + "/security/authorizations",
                                "{\"pin\": \"" + PIN + "\", \"operation\": " + operation + "}")
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        return JSON.readTree(body).get("token").asText();
    }

    private ResultActions withdraw(TestUsers.Owner owner, String token) throws Exception {
        return mvc.perform(
                post("/accounts/{id}/withdrawals", owner.accountId())
                        .with(owner.auth())
                        .header(MovementAuthorizations.HEADER, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amountCents\": 100}"));
    }

    private ResultActions postJson(TestUsers.Owner owner, String path, String json)
            throws Exception {
        return mvc.perform(
                post(path)
                        .with(owner.auth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json));
    }

    private static JsonNode json(ResultActions actions) throws Exception {
        return JSON.readTree(
                actions.andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private static String credentialBody(JsonNode options, ObjectNode credential) {
        ObjectNode body =
                JSON.createObjectNode().put("requestId", options.get("requestId").asText());
        body.set("credential", credential);
        return body.toString();
    }

    private ResultActions login(
            MockHttpSession session, TestUsers.Csrf csrf, String email, String password)
            throws Exception {
        return mvc.perform(
                post("/auth/login")
                        .session(session)
                        .header(csrf.header(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                JSON.createObjectNode()
                                        .put("email", email)
                                        .put("password", password)
                                        .toString()));
    }
}
