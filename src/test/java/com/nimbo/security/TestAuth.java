package com.nimbo.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jayway.jsonpath.JsonPath;

import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lets older tests use the real confirmation flow: register the account's test PIN once and request
 * a token through the API for every outgoing movement, exactly as the app does.
 */
public final class TestAuth {

    // Fictitious PIN used only by automated tests.
    public static final String PIN = "246810";

    private TestAuth() {}

    /** Registers the test PIN if the account does not already have one. */
    public static void ensurePin(MockMvc mvc, UUID accountId) throws Exception {
        String status =
                mvc.perform(get("/accounts/{id}/security", accountId))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        if (!Boolean.TRUE.equals(JsonPath.read(status, "$.pinConfigured"))) {
            mvc.perform(
                    post("/accounts/{id}/security/pin", accountId)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(
                                    "{\"pin\": \""
                                            + PIN
                                            + "\", \"pinConfirmation\": \""
                                            + PIN
                                            + "\"}"));
        }
    }

    /**
     * Requests authorization for the operation (JSON representation of the {@code operation}
     * object). Returns null when the operation is invalid so the test can submit without a token
     * and check route-level validation.
     */
    public static String token(MockMvc mvc, UUID accountId, String operationJson) throws Exception {
        MockHttpServletResponse response = authorize(mvc, accountId, operationJson);
        if (response.getStatus() == 409) { // PIN_NOT_CONFIGURED: register the PIN and retry once.
            ensurePin(mvc, accountId);
            response = authorize(mvc, accountId, operationJson);
        }
        return response.getStatus() == 201
                ? JsonPath.read(response.getContentAsString(), "$.token")
                : null;
    }

    private static MockHttpServletResponse authorize(
            MockMvc mvc, UUID accountId, String operationJson) throws Exception {
        return mvc.perform(
                        post("/accounts/{id}/security/authorizations", accountId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"pin\": \""
                                                + PIN
                                                + "\", \"operation\": "
                                                + operationJson
                                                + "}"))
                .andReturn()
                .getResponse();
    }

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern WITHDRAWAL = Pattern.compile("^/accounts/([^/]+)/withdrawals$");
    private static final Pattern PIX = Pattern.compile("^/accounts/([^/]+)/pix/transfers$");

    /**
     * POST as the app does: if the route debits the account (withdrawal, transfer, or Pix), first
     * request authorization bound to the same contents and include the token. Send other routes
     * directly.
     */
    public static ResultActions postAuthorized(MockMvc mvc, String path, String json)
            throws Exception {
        return postWithToken(mvc, path, json, tokenFor(mvc, path, json));
    }

    private static String tokenFor(MockMvc mvc, String path, String json) throws Exception {
        JsonNode body;
        try {
            body = JSON.readTree(json);
        } catch (Exception malformed) {
            return null; // Invalid body: the route returns MALFORMED_REQUEST before checking
                         // authorization.
        }
        if (body == null || !body.isObject()) {
            return null;
        }
        ObjectNode operation = JSON.createObjectNode();
        UUID source;
        Matcher withdrawal = WITHDRAWAL.matcher(path);
        Matcher pix = PIX.matcher(path);
        if (withdrawal.matches()) {
            source = uuid(withdrawal.group(1));
            operation.put("type", "WITHDRAWAL").set("amountCents", body.get("amountCents"));
        } else if (pix.matches()) {
            source = uuid(pix.group(1));
            operation.put("type", "PIX").setAll((ObjectNode) body);
        } else if (path.equals("/transfers")) {
            source = uuid(body.path("fromAccountId").asText());
            operation.put("type", "TRANSFER").set("toAccountId", body.get("toAccountId"));
            operation.set("amountCents", body.get("amountCents"));
        } else {
            return null;
        }
        return source == null ? null : token(mvc, source, JSON.writeValueAsString(operation));
    }

    private static UUID uuid(String text) {
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public static ResultActions postWithToken(MockMvc mvc, String path, String json, String token)
            throws Exception {
        var request = post(path).contentType(MediaType.APPLICATION_JSON).content(json);
        if (token != null) {
            request.header(MovementAuthorizations.HEADER, token);
        }
        return mvc.perform(request);
    }

    public static String withdrawal(Object amountCents) {
        return "{\"type\": \"WITHDRAWAL\", \"amountCents\": " + amountCents + "}";
    }

    public static String transfer(Object toAccountId, Object amountCents) {
        return "{\"type\": \"TRANSFER\", \"toAccountId\": "
                + quoted(toAccountId)
                + ", \"amountCents\": "
                + amountCents
                + "}";
    }

    public static String pix(
            String key, Object keyType, Object keyId, Object amountCents, String description) {
        return "{\"type\": \"PIX\", \"key\": "
                + quoted(key)
                + ", \"keyType\": "
                + quoted(keyType)
                + ", \"keyId\": "
                + quoted(keyId)
                + ", \"amountCents\": "
                + amountCents
                + ", \"description\": "
                + quoted(description)
                + "}";
    }

    private static String quoted(Object value) {
        return value == null ? "null" : "\"" + value + "\"";
    }
}
