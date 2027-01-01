package com.nimbo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbo.account.FictitiousNames;
import com.nimbo.auth.TestUsers;
import com.nimbo.security.MovementAuthorizations;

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

/**
 * HTTP test client for a real Tomcat server, following the browser flow: fetch {@code GET
 * /auth/csrf}, register or sign in, retain the {@code NIMBO_SESSION} cookie, and send the CSRF
 * header on every mutation.
 *
 * <p>{@link #get}, {@link #post}, and {@link #delete} use the session owning the relevant account
 * (path {@code /accounts/{id}} or source of {@code POST /transfers}). Use {@link
 * #send(HttpRequest.Builder, Session)} for requests without a session or with a different one.
 */
public final class LiveApi {

    public static final String COOKIE = "NIMBO_SESSION";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern ACCOUNT_PATH = Pattern.compile("^/accounts/([^/?]+)");

    private final HttpClient client =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final int port;
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();

    public LiveApi(int port) {
        this.port = port;
    }

    /** Session cookie and CSRF token for an authenticated or anonymous session. */
    public record Session(
            UUID accountId, String email, String cookie, String csrfHeader, String csrfToken) {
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

    /**
     * Registers a new account using a fictitious email and test password and retains the session.
     */
    public UUID register() {
        return register(TestUsers.freshEmail("http"), TestUsers.PASSWORD).accountId();
    }

    public Session register(String email, String password) {
        Session anonymous = anonymous();
        String body =
                JSON.createObjectNode()
                        .put("email", email)
                        .put("holderName", FictitiousNames.next())
                        .put("password", password)
                        .put("passwordConfirmation", password)
                        .toString();
        return remember(expect(201, send(jsonPost("/auth/register", body), anonymous)), anonymous);
    }

    public Session login(String email, String password) {
        Session anonymous = anonymous();
        String body =
                JSON.createObjectNode().put("email", email).put("password", password).toString();
        return remember(expect(200, send(jsonPost("/auth/login", body), anonymous)), anonymous);
    }

    /** New anonymous session with only the CSRF token required for registration and login. */
    public Session anonymous() {
        HttpResponse<String> response =
                expect(200, send(HttpRequest.newBuilder(uri("/auth/csrf")).GET(), null));
        return withCsrf(null, null, sessionCookie(response).orElseThrow(), response);
    }

    private Session remember(HttpResponse<String> response, Session before) {
        JsonNode me = json(response);
        // The session ID and CSRF token both rotate on login to prevent session fixation.
        String cookie =
                sessionCookie(response)
                        .orElseThrow(() -> new IllegalStateException("No new session cookie"));
        if (cookie.equals(before.cookie())) {
            throw new IllegalStateException("Session id did not change on sign-in");
        }
        UUID accountId = UUID.fromString(me.get("accountId").asText());
        Session session =
                csrfFor(new Session(accountId, me.get("email").asText(), cookie, null, null));
        sessions.put(accountId, session);
        return session;
    }

    /** Fetches this session's current CSRF token. */
    public Session csrfFor(Session session) {
        HttpResponse<String> response =
                expect(
                        200,
                        send(
                                HttpRequest.newBuilder(uri("/auth/csrf")).GET(),
                                new Session(null, null, session.cookie(), null, null)));
        return withCsrf(session.accountId(), session.email(), session.cookie(), response);
    }

    private Session withCsrf(
            UUID accountId, String email, String cookie, HttpResponse<String> csrfResponse) {
        JsonNode csrf = json(csrfResponse);
        return new Session(
                accountId,
                email,
                cookie,
                csrf.get("headerName").asText(),
                csrf.get("token").asText());
    }

    public Session sessionOf(UUID accountId) {
        return sessions.get(accountId);
    }

    // Requests made as the owner of the involved account.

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
        return HttpRequest.newBuilder(uri(path))
                .header("Content-Type", "application/json")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .POST(HttpRequest.BodyPublishers.ofString(json));
    }

    public HttpResponse<String> send(HttpRequest.Builder request, Session session) {
        try {
            return client.send(
                    (session == null ? request : session.apply(request)).build(),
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
            throw new AssertionError(
                    "Expected "
                            + status
                            + " but got "
                            + response.statusCode()
                            + ": "
                            + response.body());
        }
        return response;
    }

    public static Optional<String> sessionCookie(HttpResponse<?> response) {
        return response.headers().allValues("set-cookie").stream()
                .filter(value -> value.startsWith(COOKIE + "="))
                .map(
                        value ->
                                value.substring(
                                        COOKIE.length() + 1,
                                        value.indexOf(';') < 0
                                                ? value.length()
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
