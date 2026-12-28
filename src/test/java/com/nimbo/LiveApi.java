package com.nimbo;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbo.account.FictitiousNames;
import com.nimbo.auth.TestUsers;
import com.nimbo.security.MovementAuthorizations;

/**
 * Cliente HTTP de teste para um servidor real (Tomcat), como o navegador faz: busca o token em
 * {@code GET /auth/csrf}, cadastra ou entra, guarda o cookie {@code NIMBO_SESSION} e manda o
 * cabeçalho CSRF em toda mutação.
 *
 * <p>{@link #get}/{@link #post}/{@link #delete} usam a sessão do dono da conta envolvida (caminho
 * {@code /accounts/{id}} ou origem de {@code POST /transfers}). Para requisições sem sessão ou com
 * outra sessão, use {@link #send(HttpRequest.Builder, Session)}.
 */
public final class LiveApi {

    public static final String COOKIE = "NIMBO_SESSION";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern ACCOUNT_PATH = Pattern.compile("^/accounts/([^/?]+)");

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final int port;
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();

    public LiveApi(int port) {
        this.port = port;
    }

    /** Cookie de sessão e token CSRF de um usuário logado (ou de uma sessão anônima). */
    public record Session(UUID accountId, String email, String cookie, String csrfHeader, String csrfToken) {
        public HttpRequest.Builder apply(HttpRequest.Builder request) {
            if (cookie != null) {
                request.header("Cookie", COOKIE + "=" + cookie);
            }
            if (csrfToken != null) {
                request.header(csrfHeader, csrfToken);
            }
            return request;
        }
    }

    /** Cadastra uma conta nova com e-mail fictício e a senha de teste; a sessão fica guardada. */
    public UUID register() {
        return register(TestUsers.freshEmail("http"), TestUsers.PASSWORD).accountId();
    }

    public Session register(String email, String password) {
        Session anonymous = anonymous();
        String body = JSON.createObjectNode().put("email", email).put("holderName", FictitiousNames.next())
                .put("password", password).put("passwordConfirmation", password).toString();
        return remember(expect(201, send(jsonPost("/auth/register", body), anonymous)), anonymous);
    }

    public Session login(String email, String password) {
        Session anonymous = anonymous();
        String body = JSON.createObjectNode().put("email", email).put("password", password).toString();
        return remember(expect(200, send(jsonPost("/auth/login", body), anonymous)), anonymous);
    }

    /** Sessão anônima nova, só com o token CSRF (necessário para cadastro e login). */
    public Session anonymous() {
        HttpResponse<String> response = expect(200, send(HttpRequest.newBuilder(uri("/auth/csrf")).GET(), null));
        return withCsrf(null, null, sessionCookie(response).orElseThrow(), response);
    }

    private Session remember(HttpResponse<String> response, Session before) {
        JsonNode me = json(response);
        // O ID da sessão muda no login (proteção contra fixação); o token CSRF também.
        String cookie = sessionCookie(response).orElseThrow(() -> new IllegalStateException("No new session cookie"));
        if (cookie.equals(before.cookie())) {
            throw new IllegalStateException("Session id did not change on sign-in");
        }
        UUID accountId = UUID.fromString(me.get("accountId").asText());
        Session session = csrfFor(new Session(accountId, me.get("email").asText(), cookie, null, null));
        sessions.put(accountId, session);
        return session;
    }

    /** Busca o token CSRF atual desta sessão. */
    public Session csrfFor(Session session) {
        HttpResponse<String> response = expect(200, send(HttpRequest.newBuilder(uri("/auth/csrf")).GET(),
                new Session(null, null, session.cookie(), null, null)));
        return withCsrf(session.accountId(), session.email(), session.cookie(), response);
    }

    private Session withCsrf(UUID accountId, String email, String cookie, HttpResponse<String> csrfResponse) {
        JsonNode csrf = json(csrfResponse);
        return new Session(accountId, email, cookie, csrf.get("headerName").asText(), csrf.get("token").asText());
    }

    public Session sessionOf(UUID accountId) {
        return sessions.get(accountId);
    }

    // Requisições como o dono da conta envolvida.

    public HttpResponse<String> get(String path) {
        return send(HttpRequest.newBuilder(uri(path)).GET(), ownerFor(path, null));
    }

    public HttpResponse<String> delete(String path) {
        return send(HttpRequest.newBuilder(uri(path)).DELETE(), ownerFor(path, null));
    }

    public HttpResponse<String> post(String path, String json) {
        return post(path, json, null);
    }

    public HttpResponse<String> post(String path, String json, String movementToken) {
        HttpRequest.Builder request = jsonPost(path, json);
        if (movementToken != null) {
            request.header(MovementAuthorizations.HEADER, movementToken);
        }
        return send(request, ownerFor(path, json));
    }

    public HttpRequest.Builder jsonPost(String path, String json) {
        return HttpRequest.newBuilder(uri(path)).header("Content-Type", "application/json")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .POST(HttpRequest.BodyPublishers.ofString(json));
    }

    public HttpResponse<String> send(HttpRequest.Builder request, Session session) {
        try {
            return client.send((session == null ? request : session.apply(request)).build(),
                    HttpResponse.BodyHandlers.ofString());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Session ownerFor(String path, String json) {
        UUID account = null;
        Matcher matcher = ACCOUNT_PATH.matcher(path);
        if (matcher.find()) {
            account = uuid(matcher.group(1));
        } else if (path.equals("/transfers") && json != null) {
            account = uuid(json(json).path("fromAccountId").asText());
        }
        Session session = account == null ? null : sessions.get(account);
        if (session == null) {
            throw new IllegalStateException("No signed-in session for " + path);
        }
        return session;
    }

    public URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    public static HttpResponse<String> expect(int status, HttpResponse<String> response) {
        if (response.statusCode() != status) {
            throw new AssertionError("Expected " + status + " but got " + response.statusCode() + ": "
                    + response.body());
        }
        return response;
    }

    public static Optional<String> sessionCookie(HttpResponse<?> response) {
        return response.headers().allValues("set-cookie").stream()
                .filter(value -> value.startsWith(COOKIE + "="))
                .map(value -> value.substring(COOKIE.length() + 1, value.indexOf(';') < 0 ? value.length()
                        : value.indexOf(';')))
                .filter(value -> !value.isEmpty())
                .findFirst();
    }

    public static JsonNode json(HttpResponse<String> response) {
        return json(response.body());
    }

    private static JsonNode json(String text) {
        try {
            return JSON.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException("Not JSON: " + text, e);
        }
    }

    private static UUID uuid(String text) {
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
