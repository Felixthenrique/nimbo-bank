package com.nimbo;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.nimbo.auth.TestUsers;
import com.nimbo.security.SoftwareAuthenticator;
import com.nimbo.security.TestAuth;

/**
 * Reinício de verdade: sobe a aplicação inteira (Tomcat em porta aleatória), usa a API por HTTP,
 * fecha o contexto e sobe outro apontando para o mesmo banco de teste.
 *
 * <p>Precisa sobreviver: saldos, extrato (mesmos transactionId, horários e cópias de Pix), chaves Pix
 * com o mesmo keyId, hash do PIN, contador de tentativas, bloqueio e aparelhos WebAuthn com o
 * contador de assinaturas, e o login (e-mail + hash da senha). Não pode sobreviver (de propósito):
 * tokens de autorização, desafios WebAuthn pendentes e sessões de login, que ficam só em memória;
 * depois do reinício o cookie antigo dá 401 e é preciso entrar de novo com a senha.
 */
class RestartPersistenceTest {

    static final String PIN = TestAuth.PIN;
    static final String WRONG = "975310";
    static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void stateSurvivesRestartButTokensAndChallengesDoNot() throws Exception {
        UUID alice;
        UUID bob;
        String email = "reinicio." + UUID.randomUUID().toString().substring(0, 8) + "@nimbo.test";
        String keyId;
        String aliceStatement;
        String bobStatement;
        String bobKeys;
        String unusedToken;
        String depositKey = UUID.randomUUID().toString();
        String depositReceipt;
        JsonNode pendingChallenge;
        SoftwareAuthenticator device = new SoftwareAuthenticator();

        String aliceEmail = TestUsers.freshEmail("alice.reinicio");
        String bobEmail = TestUsers.freshEmail("bob.reinicio");
        String oldAliceCookie;

        // Primeira execução do servidor.
        try (App app = App.start()) {
            alice = app.createAccount(aliceEmail);
            bob = app.createAccount(bobEmail);
            oldAliceCookie = app.api.sessionOf(alice).cookie();
            depositReceipt = app.expect(200, app.api.send(
                    app.api.jsonPost("/accounts/" + alice + "/deposits", "{\"amountCents\": 10000}")
                            .setHeader("Idempotency-Key", depositKey), app.api.sessionOf(alice))).body();
            app.createPin(alice);
            app.createPin(bob);

            app.expect(201, app.post("/accounts/" + bob + "/pix-keys", "{\"key\": \"" + email + "\"}"));
            keyId = app.json(app.get("/accounts/" + alice + "/pix/recipient?key=" + email)).get("keyId").asText();
            String pixToken = app.token(alice, TestAuth.pix(email, null, keyId, 1500, "Almoço"));
            app.ok(app.post("/accounts/" + alice + "/pix/transfers", "{\"key\": \"" + email + "\", \"keyId\": \""
                    + keyId + "\", \"amountCents\": 1500, \"description\": \"Almoço\"}", pixToken));
            String transferToken = app.token(alice, TestAuth.transfer(bob, 500));
            app.ok(app.post("/transfers", "{\"fromAccountId\": \"" + alice + "\", \"toAccountId\": \"" + bob
                    + "\", \"amountCents\": 500}", transferToken));

            // Aparelho cadastrado e usado uma vez (contador 1).
            JsonNode registration = app.json(app.post("/accounts/" + alice
                    + "/security/webauthn/registration-options", "{\"pin\": \"" + PIN + "\"}"));
            app.expect(201, app.post("/accounts/" + alice + "/security/webauthn/registrations",
                    credentialBody(registration, device.register(registration.get("publicKey")))));
            JsonNode assertion = app.assertionOptions(alice, TestAuth.withdrawal(100));
            String deviceToken = app.json(app.expect(201, app.post("/accounts/" + alice
                    + "/security/webauthn/authorizations",
                    credentialBody(assertion, device.assert_(assertion.get("publicKey")))))).get("token").asText();
            app.ok(app.post("/accounts/" + alice + "/withdrawals", "{\"amountCents\": 100}", deviceToken));

            // Ficam pendentes de propósito: um token emitido e um desafio aberto.
            unusedToken = app.token(alice, TestAuth.withdrawal(100));
            pendingChallenge = app.assertionOptions(alice, TestAuth.withdrawal(100));

            // Duas tentativas erradas: restam 3.
            app.expect(403, app.verifyPin(alice, WRONG));
            app.expect(403, app.verifyPin(alice, WRONG));

            aliceStatement = app.get("/accounts/" + alice + "/statement").body();
            bobStatement = app.get("/accounts/" + bob + "/statement").body();
            bobKeys = app.get("/accounts/" + bob + "/pix-keys").body();
        }

        // Segunda execução: mesmo banco, memória nova.
        try (App app = App.start()) {
            // A sessão do navegador ficou na memória do servidor antigo: o cookie velho não vale mais.
            HttpResponse<String> stale = app.api.send(HttpRequest.newBuilder(app.api.uri("/accounts/" + alice)).GET(),
                    new LiveApi.Session(alice, aliceEmail, oldAliceCookie, null, null));
            assertThat(stale.statusCode()).isEqualTo(401);
            assertThat(stale.body()).contains("AUTHENTICATION_REQUIRED").doesNotContain("10000");
            // E-mail e hash da senha ficaram no banco: senha errada recusa, a certa entra de novo.
            assertThat(app.api.send(app.api.jsonPost("/auth/login", "{\"email\": \"" + aliceEmail
                    + "\", \"password\": \"senha-errada-123\"}"), app.api.anonymous()).statusCode()).isEqualTo(401);
            app.login(aliceEmail);
            app.login(bobEmail);

            // O comprovante idempotente também sobrevive ao reinício e ao novo login.
            JsonNode recovered = app.json(app.get("/accounts/" + alice + "/movements/" + depositKey));
            assertThat(recovered.get("status").asText()).isEqualTo("COMPLETED");
            assertThat(recovered.get("receipt")).isEqualTo(JSON.readTree(depositReceipt));
            assertThat(app.expect(200, app.api.send(
                    app.api.jsonPost("/accounts/" + alice + "/deposits", "{\"amountCents\": 10000}")
                            .setHeader("Idempotency-Key", depositKey), app.api.sessionOf(alice))).body())
                    .isEqualTo(depositReceipt);

            assertThat(app.get("/accounts/" + alice + "/statement").body()).isEqualTo(aliceStatement);
            assertThat(app.get("/accounts/" + bob + "/statement").body()).isEqualTo(bobStatement);
            assertThat(app.get("/accounts/" + alice).body()).isEqualTo("7900");
            assertThat(app.get("/accounts/" + bob).body()).isEqualTo("2000");

            JsonNode statement = JSON.readTree(aliceStatement);
            assertThat(statement.at("/transactions/1/pixKey").asText()).isEqualTo(email);
            assertThat(statement.at("/transactions/1/counterpartyAccountId").isNull()).isTrue();
            JsonNode bobSide = JSON.readTree(bobStatement).at("/transactions/0");
            assertThat(bobSide.get("transactionId")).isEqualTo(statement.at("/transactions/1/transactionId"));

            // Mesma chave, mesmo keyId: a consulta feita antes do reinício continua valendo.
            assertThat(app.get("/accounts/" + bob + "/pix-keys").body()).isEqualTo(bobKeys);
            assertThat(app.json(app.get("/accounts/" + alice + "/pix/recipient?key=" + email)).get("keyId").asText())
                    .isEqualTo(keyId);

            // PIN e tentativas continuam gravados; ninguém cadastra outro PIN depois do reinício.
            JsonNode security = app.json(app.get("/accounts/" + alice + "/security"));
            assertThat(security.get("pinConfigured").asBoolean()).isTrue();
            assertThat(security.get("remainingAttempts").asInt()).isEqualTo(3);
            assertThat(security.at("/device/credentials/0/credentialId").asText()).isEqualTo(device.credentialIdB64());
            assertThat(app.post("/accounts/" + alice + "/security/pin",
                    "{\"pin\": \"135792\", \"pinConfirmation\": \"135792\"}").body())
                    .contains("PIN_ALREADY_CONFIGURED");

            // O que era só da memória não vale mais.
            HttpResponse<String> oldToken = app.post("/accounts/" + alice + "/withdrawals", "{\"amountCents\": 100}",
                    unusedToken);
            assertThat(oldToken.statusCode()).isEqualTo(403);
            assertThat(oldToken.body()).contains("AUTHORIZATION_INVALID");
            assertThat(app.post("/accounts/" + alice + "/security/webauthn/authorizations",
                    credentialBody(pendingChallenge, device.assert_(pendingChallenge.get("publicKey")))).body())
                    .contains("WEBAUTHN_CHALLENGE_INVALID");
            assertThat(app.get("/accounts/" + alice).body()).isEqualTo("7900");

            // O aparelho cadastrado continua autorizando, e o contador gravado barra respostas antigas.
            JsonNode fresh = app.assertionOptions(alice, TestAuth.withdrawal(100));
            app.expect(201, app.post("/accounts/" + alice + "/security/webauthn/authorizations",
                    credentialBody(fresh, device.assertWithCounter(fresh.get("publicKey"), 10))));
            JsonNode replay = app.assertionOptions(alice, TestAuth.withdrawal(100));
            assertThat(app.post("/accounts/" + alice + "/security/webauthn/authorizations",
                    credentialBody(replay, device.assertWithCounter(replay.get("publicKey"), 10))).body())
                    .contains("WEBAUTHN_FAILED");
            JdbcTemplate jdbc = app.context.getBean(JdbcTemplate.class);
            assertThat(jdbc.queryForObject("select signature_count from webauthn_credentials where credential_id = ?",
                    Long.class, device.credentialIdB64())).isEqualTo(10L);

            // Remover a chave depois não muda o extrato já gravado.
            String bobKeyId = app.json(app.get("/accounts/" + bob + "/pix-keys")).get(0).get("keyId").asText();
            app.expect(204, app.delete("/accounts/" + bob + "/pix-keys/" + bobKeyId));
            assertThat(app.get("/accounts/" + alice + "/statement").body()).isEqualTo(aliceStatement);

            // Mais três erros completam as cinco tentativas e bloqueiam a conta.
            app.expect(403, app.verifyPin(alice, WRONG));
            app.expect(403, app.verifyPin(alice, WRONG));
            app.expect(429, app.verifyPin(alice, WRONG));
        }

        // Terceira execução: o bloqueio também sobrevive ao reinício.
        try (App app = App.start()) {
            app.login(aliceEmail);
            HttpResponse<String> locked = app.verifyPin(alice, PIN);
            assertThat(locked.statusCode()).isEqualTo(429);
            assertThat(locked.body()).contains("PIN_LOCKED");
            assertThat(app.json(app.get("/accounts/" + alice + "/security")).get("pinLocked").asBoolean()).isTrue();
            assertThat(app.get("/accounts/" + alice + "/statement").body()).isEqualTo(aliceStatement);
        }
    }

    private static String credentialBody(JsonNode options, ObjectNode credential) {
        ObjectNode body = JSON.createObjectNode().put("requestId", options.get("requestId").asText());
        body.set("credential", credential);
        return body.toString();
    }

    /** Uma execução completa do servidor, falando com ele só por HTTP (com sessão e CSRF de verdade). */
    private static final class App implements AutoCloseable {
        final ConfigurableApplicationContext context;
        final LiveApi api;

        private App(ConfigurableApplicationContext context) {
            this.context = context;
            this.api = new LiveApi(context.getEnvironment().getRequiredProperty("local.server.port", Integer.class));
        }

        static App start() {
            return new App(new SpringApplicationBuilder(NimboApplication.class)
                    .properties("server.port=0", "spring.main.banner-mode=off")
                    .run());
        }

        @Override
        public void close() {
            context.close();
        }

        UUID createAccount(String email) {
            return api.register(email, TestUsers.PASSWORD).accountId();
        }

        void login(String email) {
            api.login(email, TestUsers.PASSWORD);
        }

        void createPin(UUID id) {
            expect(201, post("/accounts/" + id + "/security/pin",
                    "{\"pin\": \"" + PIN + "\", \"pinConfirmation\": \"" + PIN + "\"}"));
        }

        HttpResponse<String> verifyPin(UUID id, String pin) {
            return post("/accounts/" + id + "/security/pin/verification", "{\"pin\": \"" + pin + "\"}");
        }

        String token(UUID id, String operation) throws Exception {
            return json(expect(201, post("/accounts/" + id + "/security/authorizations",
                    "{\"pin\": \"" + PIN + "\", \"operation\": " + operation + "}"))).get("token").asText();
        }

        JsonNode assertionOptions(UUID id, String operation) throws Exception {
            return json(ok(post("/accounts/" + id + "/security/webauthn/authentication-options",
                    "{\"operation\": " + operation + "}")));
        }

        HttpResponse<String> ok(HttpResponse<String> response) {
            return expect(200, response);
        }

        HttpResponse<String> expect(int status, HttpResponse<String> response) {
            assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
            return response;
        }

        JsonNode json(HttpResponse<String> response) throws Exception {
            return JSON.readTree(response.body());
        }

        HttpResponse<String> get(String path) {
            return api.get(path);
        }

        HttpResponse<String> delete(String path) {
            return api.delete(path);
        }

        HttpResponse<String> post(String path, String json) {
            return api.post(path, json);
        }

        HttpResponse<String> post(String path, String json, String token) {
            return api.post(path, json, token);
        }
    }
}
