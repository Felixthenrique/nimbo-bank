package com.nimbo.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import com.nimbo.account.AccountService;
import com.nimbo.security.MovementAuthorizations;
import com.nimbo.security.MutableClock;
import com.nimbo.security.TestAuth;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Exercises registration, login, logout, CSRF, and account-owner authorization through the API with
 * real Spring Security. No requests are automatically routed: each explicitly specifies its
 * session, if any, to verify unauthorized cases.
 */
@SpringBootTest
@Import(AuthApiTest.ClockConfig.class)
@ExtendWith(OutputCaptureExtension.class)
class AuthApiTest {

    static final ObjectMapper JSON = new ObjectMapper();
    static final String PASSWORD = TestUsers.PASSWORD;

    @TestConfiguration
    static class ClockConfig {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock();
        }
    }

    @Autowired WebApplicationContext context;

    @Autowired JdbcTemplate jdbc;

    @Autowired PasswordEncoder passwordEncoder;

    @Autowired AccountService accountService;

    @Autowired MutableClock clock;

    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    // Registration.

    @Test
    void registrationCreatesAccountAndLoginTogetherAndSignsIn(CapturedOutput output)
            throws Exception {
        String email = TestUsers.freshEmail("cadastro");
        MockHttpSession session = new MockHttpSession();
        TestUsers.Csrf csrf = TestUsers.csrf(mvc, session);
        assertThat(csrf.header()).isEqualTo("X-CSRF-TOKEN");
        String anonymousId = session.getId();

        String body =
                register(
                                session,
                                csrf,
                                "  " + email.toUpperCase() + " ",
                                "  Lia   Cirro ",
                                PASSWORD,
                                PASSWORD)
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.email").value(email))
                        .andExpect(jsonPath("$.holderName").value("Lia Cirro"))
                        .andExpect(jsonPath("$.password").doesNotExist())
                        .andExpect(content().string(not(containsString(PASSWORD))))
                        .andExpect(content().string(not(containsString("bcrypt"))))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        UUID accountId = UUID.fromString(JsonPath.read(body, "$.accountId"));

        // The user is signed in immediately with a rotated session ID to prevent fixation.
        assertThat(session.getId()).isNotEqualTo(anonymousId);
        mvc.perform(get("/auth/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountId").value(accountId.toString()));
        mvc.perform(get("/accounts/{id}", accountId).session(session))
                .andExpect(content().string("0"));

        // Database state: sign-in linked to its account, normalized email, and only a salted BCrypt
        // hash.
        String hash =
                jdbc.queryForObject(
                        "select password_hash from user_logins where account_id = ?",
                        String.class,
                        accountId);
        assertThat(hash).startsWith("{bcrypt}$2a$04$").doesNotContain(PASSWORD);
        assertThat(passwordEncoder.matches(PASSWORD, hash)).isTrue();
        assertThat(passwordEncoder.matches("outra-senha-123", hash)).isFalse();
        assertThat(
                        jdbc.queryForObject(
                                "select email from user_logins where account_id = ?",
                                String.class,
                                accountId))
                .isEqualTo(email);
        // The same password on another account produces a different hash because the salt is
        // random.
        TestUsers.Owner other = TestUsers.register(mvc);
        assertThat(
                        jdbc.queryForObject(
                                "select password_hash from user_logins where account_id = ?",
                                String.class,
                                other.accountId()))
                .isNotEqualTo(hash);
        // Neither the password nor hash appears in logs.
        assertThat(output.getAll()).doesNotContain(PASSWORD).doesNotContain(hash);
    }

    @Test
    void existingLongerPasswordStillSignsIn() throws Exception {
        TestUsers.Owner owner = TestUsers.register(mvc);
        String email =
                jdbc.queryForObject(
                        "select email from user_logins where account_id = ?",
                        String.class,
                        owner.accountId());
        String legacy = "senha-anterior-de-teste-42";
        jdbc.update(
                "update user_logins set password_hash = ? where account_id = ?",
                passwordEncoder.encode(legacy),
                owner.accountId());
        MockHttpSession session = new MockHttpSession();
        TestUsers.Csrf csrf = TestUsers.csrf(mvc, session);
        mvc.perform(
                        post("/auth/login")
                                .session(session)
                                .with(
                                        request -> {
                                            request.setRequestedSessionId(session.getId());
                                            request.setRequestedSessionIdFromCookie(true);
                                            request.setRequestedSessionIdValid(true);
                                            return request;
                                        })
                                .header(csrf.header(), csrf.token())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        JSON.createObjectNode()
                                                .put("email", email)
                                                .put("password", legacy)
                                                .toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountId").value(owner.accountId().toString()));
    }

    @Test
    void registersAndSignsInWithInternalNimboComAddress() throws Exception {
        String email = TestUsers.freshEmail("interno").replace("@nimbo.test", "@nimbo.com");
        MockHttpSession session = new MockHttpSession();
        register(session, TestUsers.csrf(mvc, session), email, "Lia Cirro", PASSWORD, PASSWORD)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value(email));
        MockHttpSession loginSession = new MockHttpSession();
        mvc.perform(
                        post("/auth/login")
                                .session(loginSession)
                                .header(
                                        TestUsers.csrf(mvc, loginSession).header(),
                                        TestUsers.csrf(mvc, loginSession).token())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        JSON.createObjectNode()
                                                .put("email", email)
                                                .put("password", PASSWORD)
                                                .toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(email));
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "lia@gmail.com|Lia Cirro|senha-boa-123|INVALID_EMAIL",
                "lia@nimbo.test.com|Lia Cirro|senha-boa-123|INVALID_EMAIL",
                "li..a@nimbo.test|Lia Cirro|senha-boa-123|INVALID_EMAIL",
                ".lia@nimbo.test|Lia Cirro|senha-boa-123|INVALID_EMAIL",
                "@nimbo.test|Lia Cirro|senha-boa-123|INVALID_EMAIL",
                "{email}|L|senha-boa-123|INVALID_NAME",
                "{email}|Lia <script>|senha-boa-123|INVALID_NAME",
                "{email}|1234|senha-boa-123|INVALID_NAME",
                "{email}|Lia Cirro|curta-1|INVALID_PASSWORD",
                "{email}|Lia Cirro|1234567890|INVALID_PASSWORD",
                "{email}|Lia Cirro|{long}|INVALID_PASSWORD",
                "{email}|Lia Cirro|{bytes}|INVALID_PASSWORD",
                "{email}|Lia Cirro|{email}|INVALID_PASSWORD"
            })
    void registrationValidatesEverythingAndCreatesNothing(
            String rawEmail, String name, String rawPassword, String code) throws Exception {
        String email = TestUsers.freshEmail("invalido");
        String finalEmail = rawEmail.replace("{email}", email);
        String password =
                rawPassword
                        .replace("{email}", email)
                        .replace("{long}", "a1".repeat(33)) // 66 characters.
                        .replace(
                                "{bytes}",
                                "🌧️".repeat(13)); // Few characters, but more than 72 UTF-8 bytes.
        long accounts = count("accounts");
        long logins = count("user_logins");

        MockHttpSession session = new MockHttpSession();
        register(session, TestUsers.csrf(mvc, session), finalEmail, name, password, password)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(code));
        assertThat(count("accounts")).isEqualTo(accounts);
        assertThat(count("user_logins")).isEqualTo(logins);
        mvc.perform(get("/auth/me").session(session)).andExpect(status().isUnauthorized());
    }

    @Test
    void passwordConfirmationMustMatch() throws Exception {
        MockHttpSession session = new MockHttpSession();
        register(
                        session,
                        TestUsers.csrf(mvc, session),
                        TestUsers.freshEmail("confirma"),
                        "Lia Cirro",
                        PASSWORD,
                        PASSWORD + "x")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PASSWORD_CONFIRMATION_MISMATCH"));
    }

    @Test
    void emailIsUniqueIgnoringCaseAndNothingIsLeftBehind() throws Exception {
        String email = TestUsers.freshEmail("unico");
        TestUsers.register(mvc, email, "Davi Garoa");
        long accounts = count("accounts");

        MockHttpSession session = new MockHttpSession();
        register(
                        session,
                        TestUsers.csrf(mvc, session),
                        email.toUpperCase(),
                        "Outra Pessoa",
                        "outra-senha-456",
                        "outra-senha-456")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REGISTRATION_REJECTED"));
        assertThat(count("accounts")).isEqualTo(accounts);
        // The original password remains valid; the failed attempt changed nothing.
        TestUsers.login(mvc, email, PASSWORD);
    }

    @Test
    void parallelRegistrationsWithTheSameEmailCreateExactlyOneAccount() throws Exception {
        String email = TestUsers.freshEmail("corrida");
        long accounts = count("accounts");
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            MockHttpSession session = new MockHttpSession();
            TestUsers.Csrf csrf = TestUsers.csrf(mvc, session);
            Callable<Integer> attempt =
                    () -> {
                        start.await();
                        return register(session, csrf, email, "Nina Brisa", PASSWORD, PASSWORD)
                                .andReturn()
                                .getResponse()
                                .getStatus();
                    };
            results.add(pool.submit(attempt));
        }
        start.countDown();
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> result : results) {
            statuses.add(result.get());
        }
        pool.shutdown();

        assertThat(statuses).filteredOn(s -> s == 201).hasSize(1);
        assertThat(statuses).filteredOn(s -> s == 409).hasSize(threads - 1);
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from user_logins where email = ?",
                                Long.class,
                                email))
                .isEqualTo(1);
        // Rejected attempts leave no orphan accounts.
        assertThat(count("accounts")).isEqualTo(accounts + 1);
    }

    @Test
    void legacyAccountCreationRouteNoLongerCreatesAccounts() throws Exception {
        long accounts = count("accounts");
        mvc.perform(post("/accounts"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));
        MockHttpSession anonymous = new MockHttpSession();
        TestUsers.Csrf csrf = TestUsers.csrf(mvc, anonymous);
        mvc.perform(post("/accounts").session(anonymous).header(csrf.header(), csrf.token()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
        TestUsers.Owner owner = TestUsers.register(mvc);
        accounts++;
        mvc.perform(post("/accounts").with(owner.auth()))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("ACCOUNT_CREATION_MOVED"));
        assertThat(count("accounts")).isEqualTo(accounts);
    }

    // Login.

    @Test
    void loginWithCorrectPasswordRotatesSessionAndCsrfToken() throws Exception {
        String email = TestUsers.freshEmail("login");
        UUID accountId = TestUsers.register(mvc, email, "Caio Estrato").accountId();

        MockHttpSession session = new MockHttpSession();
        TestUsers.Csrf before = TestUsers.csrf(mvc, session);
        String anonymousId = session.getId();
        login(session, before, "  " + email.toUpperCase() + "  ", PASSWORD)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountId").value(accountId.toString()))
                .andExpect(jsonPath("$.holderName").value("Caio Estrato"))
                .andExpect(header().string("Cache-Control", containsString("no-store")));
        assertThat(session.getId()).isNotEqualTo(anonymousId);

        // The pre-login CSRF token is no longer valid.
        mvc.perform(
                        post("/accounts/{id}/deposits", accountId)
                                .session(session)
                                .header(before.header(), before.token())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"amountCents\": 100}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));
        TestUsers.Csrf after = TestUsers.csrf(mvc, session);
        mvc.perform(
                        post("/accounts/{id}/deposits", accountId)
                                .session(session)
                                .header(after.header(), after.token())
                                .header("Idempotency-Key", UUID.randomUUID().toString())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"amountCents\": 100}"))
                .andExpect(status().isOk());
    }

    @Test
    void wrongPasswordAndUnknownEmailGetTheSameGenericAnswer() throws Exception {
        String email = TestUsers.freshEmail("generico");
        TestUsers.register(mvc, email, "Bia Orvalho");

        MockHttpServletResponse wrong = loginFresh(email, "senha-errada-1");
        MockHttpServletResponse unknown =
                loginFresh(TestUsers.freshEmail("ninguem"), "senha-errada-1");
        MockHttpServletResponse malformed = loginFresh("nao-e-email", "x");
        for (MockHttpServletResponse response : List.of(wrong, unknown, malformed)) {
            assertThat(response.getStatus()).isEqualTo(401);
            assertThat(JsonPath.<String>read(response.getContentAsString(), "$.code"))
                    .isEqualTo("INVALID_CREDENTIALS");
        }
        assertThat(wrong.getContentAsString())
                .isEqualTo(unknown.getContentAsString())
                .isEqualTo(malformed.getContentAsString());
        // The six-digit transaction PIN is not a sign-in password.
        assertThat(loginFresh(email, TestAuth.PIN).getStatus()).isEqualTo(401);
    }

    @Test
    void repeatedFailuresAreThrottledForKnownAndUnknownEmails() throws Exception {
        String email = TestUsers.freshEmail("limite");
        String unknown = TestUsers.freshEmail("limite.ninguem");
        TestUsers.register(mvc, email, "Ravi Aragem");

        for (int i = 0; i < 5; i++) {
            assertThat(loginFresh(email, "senha-errada-" + i).getStatus()).isEqualTo(401);
            assertThat(loginFresh(unknown, "senha-errada-" + i).getStatus()).isEqualTo(401);
        }
        // When locked, even the correct password fails, and an unknown email receives the same
        // response.
        MockHttpServletResponse known = loginFresh(email, PASSWORD);
        MockHttpServletResponse ghost = loginFresh(unknown, PASSWORD);
        for (MockHttpServletResponse response : List.of(known, ghost)) {
            assertThat(response.getStatus()).isEqualTo(429);
            assertThat(response.getContentAsString()).contains("LOGIN_THROTTLED");
            assertThat(response.getHeader("Retry-After")).isEqualTo("900");
        }

        clock.advance(Duration.ofMinutes(15));
        assertThat(loginFresh(email, PASSWORD).getStatus()).isEqualTo(200);
    }

    // CSRF.

    @Test
    void everyMutationNeedsTheCsrfTokenOfItsOwnSession() throws Exception {
        TestUsers.Owner owner = TestUsers.register(mvc);
        TestUsers.Owner other = TestUsers.register(mvc);
        String deposit = "{\"amountCents\": 100}";

        // Missing, fabricated, or another session's token returns 403 and changes nothing.
        mvc.perform(
                        post("/accounts/{id}/deposits", owner.accountId())
                                .session(owner.session())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(deposit))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));
        mvc.perform(
                        post("/accounts/{id}/deposits", owner.accountId())
                                .session(owner.session())
                                .header("X-CSRF-TOKEN", "inventado")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(deposit))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));
        mvc.perform(
                        post("/accounts/{id}/deposits", owner.accountId())
                                .session(owner.session())
                                .header("X-CSRF-TOKEN", other.csrfToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(deposit))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));
        // The JSON API accepts CSRF tokens only in the header, not as URL parameters.
        mvc.perform(
                        post("/accounts/{id}/deposits", owner.accountId())
                                .session(owner.session())
                                .queryParam("_csrf", owner.csrfToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(deposit))
                .andExpect(status().isForbidden());
        mvc.perform(get("/accounts/{id}", owner.accountId()).with(owner.auth()))
                .andExpect(content().string("0"));

        // Registration, login, and logout also require a token.
        mvc.perform(
                        post("/auth/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        registerJson(
                                                TestUsers.freshEmail("semcsrf"),
                                                "Lia Cirro",
                                                PASSWORD,
                                                PASSWORD)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));
        mvc.perform(
                        post("/auth/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"email\": \""
                                                + owner.email()
                                                + "\", \"password\": \""
                                                + PASSWORD
                                                + "\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));
        mvc.perform(post("/auth/logout").session(owner.session()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));
        // The rejected logout did not invalidate the session.
        mvc.perform(get("/auth/me").session(owner.session())).andExpect(status().isOk());

        // The correct token is accepted.
        mvc.perform(
                        post("/accounts/{id}/deposits", owner.accountId())
                                .with(owner.auth())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(deposit))
                .andExpect(status().isOk());
    }

    // Anonymous requests.

    @Test
    void anonymousGets401OnAccountDataAndMutationsWithoutLeaks() throws Exception {
        TestUsers.Owner owner = TestUsers.register(mvc);
        mvc.perform(
                        post("/accounts/{id}/deposits", owner.accountId())
                                .with(owner.auth())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"amountCents\": 4321}"))
                .andExpect(status().isOk());
        MockHttpSession anonymous = new MockHttpSession();
        TestUsers.Csrf csrf = TestUsers.csrf(mvc, anonymous);

        for (Route route : routes(owner.accountId())) {
            String body =
                    mvc.perform(
                                    route.build()
                                            .session(anonymous)
                                            .header(csrf.header(), csrf.token()))
                            .andExpect(status().isUnauthorized())
                            .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"))
                            .andReturn()
                            .getResponse()
                            .getContentAsString();
            assertThat(body)
                    .as(route.toString())
                    .doesNotContain("4321")
                    .doesNotContain(owner.holderName());
        }
        mvc.perform(get("/auth/me").session(anonymous)).andExpect(status().isUnauthorized());
        mvc.perform(
                        post("/pix/demo-recipients")
                                .session(anonymous)
                                .header(csrf.header(), csrf.token()))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/accounts/{id}", owner.accountId()).with(owner.auth()))
                .andExpect(content().string("4321"));
    }

    // Another user's account.

    @Test
    void signedInUserCannotReadOrMoveAnotherAccount() throws Exception {
        TestUsers.Owner alice = TestUsers.register(mvc);
        TestUsers.Owner mallory = TestUsers.register(mvc);
        mvc.perform(
                        post("/accounts/{id}/deposits", alice.accountId())
                                .with(alice.auth())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"amountCents\": 5555}"))
                .andExpect(status().isOk());
        String aliceKey = TestUsers.freshEmail("chave.alice");
        mvc.perform(
                        post("/accounts/{id}/pix-keys", alice.accountId())
                                .with(alice.auth())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"key\": \"" + aliceKey + "\"}"))
                .andExpect(status().isCreated());
        String statement =
                mvc.perform(get("/accounts/{id}/statement", alice.accountId()).with(alice.auth()))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();

        // All Alice's account routes, requested with Mallory's session and valid CSRF token, return
        // a generic 403.
        for (Route route : routes(alice.accountId())) {
            String body =
                    mvc.perform(route.build().with(mallory.auth()))
                            .andExpect(status().isForbidden())
                            .andExpect(jsonPath("$.code").value("ACCESS_DENIED"))
                            .andReturn()
                            .getResponse()
                            .getContentAsString();
            assertThat(body)
                    .as(route.toString())
                    .doesNotContain("5555")
                    .doesNotContain(alice.holderName())
                    .doesNotContain(aliceKey);
        }
        // Legacy transfer route with Alice's account as source.
        mvc.perform(
                        post("/transfers")
                                .with(mallory.auth())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"fromAccountId\": \""
                                                + alice.accountId()
                                                + "\", \"toAccountId\": \""
                                                + mallory.accountId()
                                                + "\", \"amountCents\": 100}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        // Alice's account remains unchanged: balance, statement, keys, and PIN (Mallory did not
        // create one).
        mvc.perform(get("/accounts/{id}/statement", alice.accountId()).with(alice.auth()))
                .andExpect(content().string(statement));
        mvc.perform(get("/accounts/{id}/pix-keys", alice.accountId()).with(alice.auth()))
                .andExpect(jsonPath("$[0].value").value(aliceKey));
        mvc.perform(get("/accounts/{id}/security", alice.accountId()).with(alice.auth()))
                .andExpect(jsonPath("$.pinConfigured").value(false));
    }

    @Test
    void legacyTransferChecksTheSourceButAcceptsAnyExistingRecipient() throws Exception {
        TestUsers.Owner bob = TestUsers.register(mvc);
        TestUsers.Owner alice = TestUsers.register(mvc);
        MockMvc routed = TestUsers.routedMvc(context);
        mvc.perform(
                        post("/accounts/{id}/deposits", bob.accountId())
                                .with(bob.auth())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"amountCents\": 1000}"))
                .andExpect(status().isOk());
        String json =
                "{\"fromAccountId\": \""
                        + bob.accountId()
                        + "\", \"toAccountId\": \""
                        + alice.accountId()
                        + "\", \"amountCents\": 300}";
        String token =
                TestAuth.token(routed, bob.accountId(), TestAuth.transfer(alice.accountId(), 300));
        mvc.perform(
                        post("/transfers")
                                .with(bob.auth())
                                .header(MovementAuthorizations.HEADER, token)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(json))
                .andExpect(status().isOk());
        mvc.perform(get("/accounts/{id}", alice.accountId()).with(alice.auth()))
                .andExpect(content().string("300"));
        // Bob still cannot read Alice's account.
        mvc.perform(get("/accounts/{id}", alice.accountId()).with(bob.auth()))
                .andExpect(status().isForbidden());
    }

    // Legacy accounts and example recipients.

    @Test
    void accountsWithoutLoginCannotBeReadOrClaimedByKnowingTheirId() throws Exception {
        // Account created directly through the service, like pre-V2 accounts without login.
        UUID legacy = accountService.open("Conta Antiga").accountId();
        accountService.deposit(legacy, 777);
        TestUsers.Owner someone = TestUsers.register(mvc);

        mvc.perform(get("/accounts/{id}/statement", legacy).with(someone.auth()))
                .andExpect(status().isForbidden())
                .andExpect(content().string(not(containsString("777"))));
        MockHttpSession anonymous = new MockHttpSession();
        mvc.perform(get("/accounts/{id}", legacy).session(anonymous))
                .andExpect(status().isUnauthorized());

        // Registration ignores a submitted accountId and always creates a new account.
        MockHttpSession session = new MockHttpSession();
        TestUsers.Csrf csrf = TestUsers.csrf(mvc, session);
        String body =
                mvc.perform(
                                post("/auth/register")
                                        .session(session)
                                        .with(
                                                request -> {
                                                    request.setRequestedSessionId(session.getId());
                                                    request.setRequestedSessionIdFromCookie(true);
                                                    request.setRequestedSessionIdValid(true);
                                                    return request;
                                                })
                                        .header(csrf.header(), csrf.token())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"email\": \""
                                                        + TestUsers.freshEmail("reivindica")
                                                        + "\", \"holderName\": \"Lia Cirro\", "
                                                        + "\"password\": \""
                                                        + PASSWORD
                                                        + "\", \"passwordConfirmation\": \""
                                                        + PASSWORD
                                                        + "\", \"accountId\": \""
                                                        + legacy
                                                        + "\"}"))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        assertThat(JsonPath.<String>read(body, "$.accountId")).isNotEqualTo(legacy.toString());
        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from user_logins where account_id = ?",
                                Long.class,
                                legacy))
                .isZero();
        assertThat(
                        jdbc.queryForObject(
                                "select balance_cents from accounts where account_id = ?",
                                Integer.class,
                                legacy))
                .isEqualTo(777);
    }

    @Test
    void demoRecipientIsReceiveOnlyAndNeverReadableByItsCreator() throws Exception {
        TestUsers.Owner creator = TestUsers.register(mvc);
        String body =
                mvc.perform(post("/pix/demo-recipients").with(creator.auth()))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.accountId").doesNotExist())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        String email = JsonPath.read(body, "$.keys[0].value");
        UUID recipient =
                jdbc.queryForObject(
                        "select account_id from pix_keys where key_value = ?", UUID.class, email);

        assertThat(
                        jdbc.queryForObject(
                                "select count(*) from user_logins where account_id = ?",
                                Long.class,
                                recipient))
                .isZero();
        mvc.perform(get("/accounts/{id}/statement", recipient).with(creator.auth()))
                .andExpect(status().isForbidden());
        // An example recipient's Pix email key is not a sign-in.
        assertThat(loginFresh(email, PASSWORD).getStatus()).isEqualTo(401);
    }

    // Logout and session.

    @Test
    void logoutInvalidatesTheSessionAndClearsTheCookie() throws Exception {
        TestUsers.Owner owner = TestUsers.register(mvc);
        mvc.perform(post("/auth/logout").with(owner.auth()))
                .andExpect(status().isNoContent())
                .andExpect(cookie().maxAge("NIMBO_SESSION", 0));
        assertThat(owner.session().isInvalid()).isTrue();

        // A reused session (such as a saved old cookie) can no longer read any data.
        MockHttpSession reused =
                new MockHttpSession(context.getServletContext(), owner.session().getId());
        mvc.perform(get("/auth/me").session(reused)).andExpect(status().isUnauthorized());
        mvc.perform(get("/accounts/{id}", owner.accountId()).session(reused))
                .andExpect(status().isUnauthorized());
        // Signing in again succeeds; the password remains valid.
        TestUsers.Owner again = TestUsers.login(mvc, owner.email(), PASSWORD);
        mvc.perform(get("/accounts/{id}", owner.accountId()).with(again.auth()))
                .andExpect(status().isOk());
    }

    @Test
    void privateResponsesAreNotCacheable() throws Exception {
        TestUsers.Owner owner = TestUsers.register(mvc);
        for (String path :
                List.of(
                        "/auth/me",
                        "/accounts/" + owner.accountId() + "/statement",
                        "/accounts/" + owner.accountId())) {
            mvc.perform(get(path).with(owner.auth()))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Cache-Control", containsString("no-store")))
                    .andExpect(header().string("Pragma", "no-cache"))
                    .andExpect(header().string("X-Content-Type-Options", "nosniff"));
        }
    }

    // Test helpers.

    /** All account routes: read, Pix, keys, statement, deposit, withdrawal, PIN, and WebAuthn. */
    private static List<Route> routes(UUID id) {
        String base = "/accounts/" + id;
        String op = "{\"operation\": " + TestAuth.withdrawal(100) + "}";
        return List.of(
                new Route(HttpMethod.GET, base, null),
                new Route(HttpMethod.GET, base + "/statement", null),
                new Route(HttpMethod.GET, base + "/movements/" + UUID.randomUUID(), null),
                new Route(HttpMethod.POST, base + "/deposits", "{\"amountCents\": 100}"),
                new Route(HttpMethod.POST, base + "/withdrawals", "{\"amountCents\": 100}"),
                new Route(HttpMethod.GET, base + "/pix-keys", null),
                new Route(HttpMethod.POST, base + "/pix-keys", "{\"key\": \"x@nimbo.test\"}"),
                new Route(HttpMethod.POST, base + "/pix-keys/random", null),
                new Route(HttpMethod.DELETE, base + "/pix-keys/" + UUID.randomUUID(), null),
                new Route(HttpMethod.GET, base + "/pix/recipient?key=alguem@nimbo.test", null),
                new Route(
                        HttpMethod.POST,
                        base + "/pix/transfers",
                        "{\"key\": \"alguem@nimbo.test\", \"keyId\": \""
                                + UUID.randomUUID()
                                + "\", \"amountCents\": 100}"),
                new Route(HttpMethod.GET, base + "/security", null),
                new Route(
                        HttpMethod.POST,
                        base + "/security/pin",
                        "{\"pin\": \"246810\", \"pinConfirmation\": \"246810\"}"),
                new Route(
                        HttpMethod.PUT,
                        base + "/security/pin",
                        "{\"currentPin\": \"246810\", \"newPin\": \"135792\", "
                                + "\"newPinConfirmation\": \"135792\"}"),
                new Route(
                        HttpMethod.POST,
                        base + "/security/pin/verification",
                        "{\"pin\": \"246810\"}"),
                new Route(
                        HttpMethod.POST,
                        base + "/security/authorizations",
                        "{\"pin\": \"246810\", \"operation\": " + TestAuth.withdrawal(100) + "}"),
                new Route(
                        HttpMethod.POST,
                        base + "/security/webauthn/registration-options",
                        "{\"pin\": \"246810\"}"),
                new Route(HttpMethod.POST, base + "/security/webauthn/registrations", "{}"),
                new Route(HttpMethod.POST, base + "/security/webauthn/authentication-options", op),
                new Route(HttpMethod.POST, base + "/security/webauthn/authorizations", "{}"),
                new Route(
                        HttpMethod.POST,
                        base + "/security/webauthn/credentials/removal",
                        "{\"credentialId\": \"x\", \"pin\": \"246810\"}"));
    }

    private record Route(HttpMethod method, String path, String json) {
        org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder build() {
            var builder = request(method, java.net.URI.create(path));
            return json == null
                    ? builder
                    : builder.contentType(MediaType.APPLICATION_JSON).content(json);
        }
    }

    private ResultActions register(
            MockHttpSession session,
            TestUsers.Csrf csrf,
            String email,
            String name,
            String password,
            String confirmation)
            throws Exception {
        return mvc.perform(
                post("/auth/register")
                        .session(session)
                        .with(
                                request -> {
                                    request.setRequestedSessionId(session.getId());
                                    request.setRequestedSessionIdFromCookie(true);
                                    request.setRequestedSessionIdValid(true);
                                    return request;
                                })
                        .header(csrf.header(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(registerJson(email, name, password, confirmation)));
    }

    private static String registerJson(
            String email, String name, String password, String confirmation) {
        return JSON.createObjectNode()
                .put("email", email)
                .put("holderName", name)
                .put("password", password)
                .put("passwordConfirmation", confirmation)
                .toString();
    }

    private ResultActions login(
            MockHttpSession session, TestUsers.Csrf csrf, String email, String password)
            throws Exception {
        return mvc.perform(
                post("/auth/login")
                        .session(session)
                        .with(
                                request -> {
                                    request.setRequestedSessionId(session.getId());
                                    request.setRequestedSessionIdFromCookie(true);
                                    request.setRequestedSessionIdValid(true);
                                    return request;
                                })
                        .header(csrf.header(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                JSON.createObjectNode()
                                        .put("email", email)
                                        .put("password", password)
                                        .toString()));
    }

    private MockHttpServletResponse loginFresh(String email, String password) throws Exception {
        MockHttpSession session = new MockHttpSession();
        return login(session, TestUsers.csrf(mvc, session), email, password)
                .andReturn()
                .getResponse();
    }

    private long count(String table) {
        return jdbc.queryForObject("select count(*) from " + table, Long.class);
    }
}
