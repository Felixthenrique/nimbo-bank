package com.nimbo.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbo.LiveApi;
import com.nimbo.LiveApi.Session;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.net.HttpCookie;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

/**
 * Real Tomcat session exercised over HTTP like a browser: cookie attributes, session ID rotation at
 * login, server-side invalidation on logout, and inactivity expiry (two seconds only in this test).
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "nimbo.auth.session-timeout=2s")
class AuthSessionHttpTest {

    @LocalServerPort int port;

    LiveApi api;

    @BeforeEach
    void setUp() {
        api = new LiveApi(port);
    }

    @Test
    void sessionCookieIsHttpOnlySameSiteStrictAndNeverInTheUrl() {
        HttpResponse<String> csrf =
                api.send(HttpRequest.newBuilder(api.uri("/auth/csrf")).GET(), null);
        String cookie =
                csrf.headers().allValues("set-cookie").stream()
                        .filter(value -> value.startsWith(LiveApi.COOKIE + "="))
                        .findFirst()
                        .orElseThrow();
        assertThat(cookie).contains("HttpOnly").contains("SameSite=Strict").contains("Path=/");
        // Simulator default on http://localhost: no Secure flag, since browsers would reject the
        // cookie over HTTP.
        // NIMBO_COOKIE_SECURE=true causes the attribute to be sent.
        assertThat(cookie).doesNotContainIgnoringCase("Secure");
        assertThat(csrf.body())
                .doesNotContainIgnoringCase("jsessionid")
                .doesNotContain(LiveApi.sessionCookie(csrf).get());
        assertThat(csrf.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
    }

    @Test
    void signInChangesTheSessionIdAndTheOldIdStaysAnonymous() {
        String email = TestUsers.freshEmail("fixacao");
        UUID accountId = api.register(email, TestUsers.PASSWORD).accountId();
        Session anonymous = api.anonymous();

        HttpResponse<String> login =
                api.send(
                        api.jsonPost(
                                "/auth/login",
                                "{\"email\": \""
                                        + email
                                        + "\", \"password\": \""
                                        + TestUsers.PASSWORD
                                        + "\"}"),
                        anonymous);
        assertThat(login.statusCode()).isEqualTo(200);
        String newId = LiveApi.sessionCookie(login).orElseThrow();
        assertThat(newId).isNotEqualTo(anonymous.cookie());

        // An attacker who supplied the old session ID still has no access after login.
        assertThat(me(anonymous.cookie()).statusCode()).isEqualTo(401);
        assertThat(get("/accounts/" + accountId, anonymous.cookie()).statusCode()).isEqualTo(401);
        assertThat(me(newId).statusCode()).isEqualTo(200);
    }

    @Test
    void registrationChangesTheSessionIdAndTheOldIdStaysAnonymous() {
        String email = TestUsers.freshEmail("registration-fixation");
        Session anonymous = api.anonymous();
        String password = TestUsers.PASSWORD;
        HttpResponse<String> registration =
                api.send(
                        api.jsonPost(
                                "/auth/register",
                                "{\"email\":\""
                                        + email
                                        + "\",\"holderName\":\"Lia Cirro\",\"password\":\""
                                        + password
                                        + "\",\"passwordConfirmation\":\""
                                        + password
                                        + "\"}"),
                        anonymous);
        assertThat(registration.statusCode()).isEqualTo(201);
        String newId = LiveApi.sessionCookie(registration).orElseThrow();
        assertThat(newId).isNotEqualTo(anonymous.cookie());
        assertThat(me(anonymous.cookie()).statusCode()).isEqualTo(401);
        assertThat(me(newId).statusCode()).isEqualTo(200);
    }

    @Test
    void logoutInvalidatesTheServerSessionAndExpiresTheCookie() {
        Session session = api.register(TestUsers.freshEmail("logout"), TestUsers.PASSWORD);
        HttpResponse<String> logout = api.send(api.jsonPost("/auth/logout", ""), session);
        assertThat(logout.statusCode()).isEqualTo(204);
        assertThat(logout.headers().allValues("set-cookie"))
                .anyMatch(
                        value ->
                                value.startsWith(LiveApi.COOKIE + "=;")
                                        && HttpCookie.parse(value).stream()
                                                .anyMatch(HttpCookie::hasExpired));

        // A saved old cookie cannot regain access.
        assertThat(me(session.cookie()).statusCode()).isEqualTo(401);
        HttpResponse<String> statement =
                get("/accounts/" + session.accountId() + "/statement", session.cookie());
        assertThat(statement.statusCode()).isEqualTo(401);
        assertThat(statement.body())
                .contains("AUTHENTICATION_REQUIRED")
                .doesNotContain("transactions");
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
        // Credentials remain valid; signing in again works.
        Session again = api.login(session.email(), TestUsers.PASSWORD);
        assertThat(get("/accounts/" + session.accountId(), again.cookie()).body()).isEqualTo("0");
    }

    private HttpResponse<String> me(String cookie) {
        return get("/auth/me", cookie);
    }

    private HttpResponse<String> get(String path, String cookie) {
        return api.send(
                HttpRequest.newBuilder(api.uri(path)).GET(),
                new Session(null, null, cookie, null, null));
    }
}
