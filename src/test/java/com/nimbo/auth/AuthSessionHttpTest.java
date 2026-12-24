package com.nimbo.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.nimbo.LiveApi;
import com.nimbo.LiveApi.Session;

/**
 * Sessão de verdade no Tomcat, falando por HTTP como o navegador: atributos do cookie, troca do ID
 * no login, logout que invalida no servidor e expiração por inatividade (2 s só neste teste).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "nimbo.auth.session-timeout=2s")
class AuthSessionHttpTest {

    @LocalServerPort
    int port;

    LiveApi api;

    @BeforeEach
    void setUp() {
        api = new LiveApi(port);
    }

    @Test
    void sessionCookieIsHttpOnlySameSiteStrictAndNeverInTheUrl() {
        HttpResponse<String> csrf = api.send(HttpRequest.newBuilder(api.uri("/auth/csrf")).GET(), null);
        String cookie = csrf.headers().allValues("set-cookie").stream()
                .filter(value -> value.startsWith(LiveApi.COOKIE + "=")).findFirst().orElseThrow();
        assertThat(cookie).contains("HttpOnly").contains("SameSite=Strict").contains("Path=/");
        // Padrão do simulador em http://localhost: sem Secure (o navegador recusaria o cookie em http).
        // Com NIMBO_COOKIE_SECURE=true o atributo passa a ser enviado.
        assertThat(cookie).doesNotContainIgnoringCase("Secure");
        assertThat(csrf.body()).doesNotContainIgnoringCase("jsessionid").doesNotContain(LiveApi.sessionCookie(csrf).get());
        assertThat(csrf.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
    }

    @Test
    void signInChangesTheSessionIdAndTheOldIdStaysAnonymous() {
        String email = TestUsers.freshEmail("fixacao");
        UUID accountId = api.register(email, TestUsers.PASSWORD).accountId();
        Session anonymous = api.anonymous();

        HttpResponse<String> login = api.send(api.jsonPost("/auth/login", "{\"email\": \"" + email
                + "\", \"password\": \"" + TestUsers.PASSWORD + "\"}"), anonymous);
        assertThat(login.statusCode()).isEqualTo(200);
        String newId = LiveApi.sessionCookie(login).orElseThrow();
        assertThat(newId).isNotEqualTo(anonymous.cookie());

        // Quem plantou o ID antigo (fixação de sessão) continua sem acesso.
        assertThat(me(anonymous.cookie()).statusCode()).isEqualTo(401);
        assertThat(get("/accounts/" + accountId, anonymous.cookie()).statusCode()).isEqualTo(401);
        assertThat(me(newId).statusCode()).isEqualTo(200);
    }

    @Test
    void logoutInvalidatesTheServerSessionAndExpiresTheCookie() {
        Session session = api.register(TestUsers.freshEmail("logout"), TestUsers.PASSWORD);
        HttpResponse<String> logout = api.send(api.jsonPost("/auth/logout", ""), session);
        assertThat(logout.statusCode()).isEqualTo(204);
        assertThat(logout.headers().allValues("set-cookie"))
                .anyMatch(value -> value.startsWith(LiveApi.COOKIE + "=;") && value.contains("Max-Age=0"));

        // Um cookie antigo guardado em algum lugar não volta a funcionar.
        assertThat(me(session.cookie()).statusCode()).isEqualTo(401);
        HttpResponse<String> statement = get("/accounts/" + session.accountId() + "/statement", session.cookie());
        assertThat(statement.statusCode()).isEqualTo(401);
        assertThat(statement.body()).contains("AUTHENTICATION_REQUIRED").doesNotContain("transactions");
    }

    @Test
    void idleSessionExpiresAndPrivateDataIsNoLongerServed() throws Exception {
        Session session = api.register(TestUsers.freshEmail("expira"), TestUsers.PASSWORD);
        assertThat(me(session.cookie()).statusCode()).isEqualTo(200);

        Thread.sleep(3_500);

        assertThat(me(session.cookie()).statusCode()).isEqualTo(401);
        HttpResponse<String> balance = get("/accounts/" + session.accountId(), session.cookie());
        assertThat(balance.statusCode()).isEqualTo(401);
        assertThat(balance.body()).contains("AUTHENTICATION_REQUIRED");
        // As credenciais continuam valendo: basta entrar de novo.
        Session again = api.login(session.email(), TestUsers.PASSWORD);
        assertThat(get("/accounts/" + session.accountId(), again.cookie()).body()).isEqualTo("0");
    }

    private HttpResponse<String> me(String cookie) {
        return get("/auth/me", cookie);
    }

    private HttpResponse<String> get(String path, String cookie) {
        return api.send(HttpRequest.newBuilder(api.uri(path)).GET(), new Session(null, null, cookie, null, null));
    }
}
