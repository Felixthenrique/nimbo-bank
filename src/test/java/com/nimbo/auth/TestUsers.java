package com.nimbo.auth;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbo.account.FictitiousNames;

/**
 * Usuários de teste criados pela API de verdade: {@code GET /auth/csrf}, {@code POST /auth/register}
 * (com o token CSRF real no cabeçalho) e de novo {@code GET /auth/csrf}, porque o token muda no login.
 * Nada aqui desliga a segurança: cada requisição leva a sessão e o token de um dono real.
 *
 * <p>{@link #routedMvc} serve aos testes antigos, escritos antes do login: cada requisição vai com a
 * sessão do dono da conta do caminho ({@code /accounts/{id}/...}) ou da origem de {@code POST /transfers}.
 * Conta sem dono conhecido (ID inventado) vai com a sessão de um terceiro, e a API responde 403.
 */
public final class TestUsers {

    // Senha fictícia usada só nos testes automatizados.
    public static final String PASSWORD = "NuvemTeste42!";

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Map<UUID, Owner> OWNERS = new ConcurrentHashMap<>();
    private static final Pattern ACCOUNT_PATH = Pattern.compile("^/accounts/([^/]+)");

    private TestUsers() {
    }

    /** Sessão logada do dono de uma conta, com o token CSRF atual dessa sessão. */
    public record Owner(UUID accountId, String email, String holderName, MockHttpSession session, String csrfHeader,
                        String csrfToken) {
        /** Envia a requisição como este usuário: cookie de sessão + token CSRF. */
        public RequestPostProcessor auth() {
            return request -> {
                request.setSession(session);
                request.addHeader(csrfHeader, csrfToken);
                String path = request.getRequestURI();
                if ("POST".equals(request.getMethod()) && (path.equals("/transfers")
                        || path.endsWith("/deposits") || path.endsWith("/withdrawals") || path.endsWith("/pix/transfers"))
                        && request.getHeader("Idempotency-Key") == null) {
                    request.addHeader("Idempotency-Key", UUID.randomUUID().toString());
                }
                return request;
            };
        }
    }

    public static String freshEmail(String prefix) {
        return prefix + "." + UUID.randomUUID().toString().substring(0, 12) + "@nimbo.test";
    }

    public static Owner register(MockMvc mvc) throws Exception {
        return register(mvc, freshEmail("teste"), FictitiousNames.next());
    }

    public static Owner register(MockMvc mvc, String email, String holderName) throws Exception {
        MockHttpSession session = new MockHttpSession();
        Csrf csrf = csrf(mvc, session);
        String body = JSON.createObjectNode().put("email", email).put("holderName", holderName)
                .put("password", PASSWORD).put("passwordConfirmation", PASSWORD).toString();
        MockHttpServletResponse response = mvc.perform(post("/auth/register").session(session)
                .header(csrf.header, csrf.token).contentType(MediaType.APPLICATION_JSON).content(body))
                .andReturn().getResponse();
        if (response.getStatus() != 201) {
            throw new IllegalStateException("Registration failed: " + response.getStatus() + " "
                    + response.getContentAsString());
        }
        JsonNode me = JSON.readTree(response.getContentAsString());
        return remember(mvc, session, me);
    }

    /** Login com e-mail e senha; devolve a sessão nova (o ID da sessão muda no login). */
    public static Owner login(MockMvc mvc, String email, String password) throws Exception {
        MockHttpSession session = new MockHttpSession();
        Csrf csrf = csrf(mvc, session);
        String body = JSON.createObjectNode().put("email", email).put("password", password).toString();
        MockHttpServletResponse response = mvc.perform(post("/auth/login").session(session)
                .header(csrf.header, csrf.token).contentType(MediaType.APPLICATION_JSON).content(body))
                .andReturn().getResponse();
        if (response.getStatus() != 200) {
            throw new IllegalStateException("Login failed: " + response.getStatus());
        }
        return remember(mvc, session, JSON.readTree(response.getContentAsString()));
    }

    private static Owner remember(MockMvc mvc, MockHttpSession session, JsonNode me) throws Exception {
        Csrf fresh = csrf(mvc, session);
        Owner owner = new Owner(UUID.fromString(me.get("accountId").asText()), me.get("email").asText(),
                me.get("holderName").asText(), session, fresh.header, fresh.token);
        OWNERS.put(owner.accountId(), owner);
        return owner;
    }

    public static Owner ownerOf(UUID accountId) {
        Owner owner = OWNERS.get(accountId);
        if (owner == null) {
            throw new IllegalStateException("No test owner for " + accountId);
        }
        return owner;
    }

    public record Csrf(String header, String token) {
    }

    public static Csrf csrf(MockMvc mvc, MockHttpSession session) throws Exception {
        JsonNode body = JSON.readTree(mvc.perform(get("/auth/csrf").session(session)).andReturn().getResponse()
                .getContentAsString());
        return new Csrf(body.get("headerName").asText(), body.get("token").asText());
    }

    /**
     * MockMvc com o Spring Security de verdade em que cada requisição sem sessão explícita sai com a
     * sessão do dono da conta envolvida (veja a descrição da classe).
     */
    public static MockMvc routedMvc(WebApplicationContext context) throws Exception {
        AtomicReference<Owner> bystander = new AtomicReference<>();
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity())
                .defaultRequest(get("/").with(asOwner(bystander))).build();
        bystander.set(register(mvc, freshEmail("terceiro"), "Terceira Pessoa"));
        return mvc;
    }

    private static RequestPostProcessor asOwner(AtomicReference<Owner> bystander) {
        return request -> {
            if (request.getRequestURI().startsWith("/auth/") || request.getSession(false) != null) {
                return request;
            }
            UUID acting = actingAccount(request.getRequestURI(), request.getMethod(), request.getContentAsByteArray());
            Owner owner = acting == null ? null : OWNERS.get(acting);
            Owner chosen = owner != null ? owner : bystander.get();
            return chosen == null ? request : chosen.auth().postProcessRequest(request);
        };
    }

    private static UUID actingAccount(String uri, String method, byte[] body) {
        Matcher path = ACCOUNT_PATH.matcher(uri);
        if (path.find()) {
            return uuid(path.group(1));
        }
        if ("POST".equals(method) && "/transfers".equals(uri) && body != null) {
            try {
                return uuid(JSON.readTree(body).path("fromAccountId").asText());
            } catch (Exception malformed) {
                return null;
            }
        }
        return null;
    }

    private static UUID uuid(String text) {
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException | NullPointerException e) {
            return null;
        }
    }
}
