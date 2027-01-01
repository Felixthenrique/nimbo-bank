package com.nimbo.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.security.SecureRandom;
import java.util.Base64;

/**
 * Random scope for the login session, binding movement tokens and WebAuthn challenges to the
 * requesting session. Stored as an HttpSession attribute, removed on logout or expiry, and
 * regenerated at every login ({@link #renew}).
 *
 * <p>The value stays server-side rather than being sent to the browser. Outside an HTTP request,
 * such as in unit tests, a fixed scope is used that never matches a real session.
 */
@Component
public class SessionScope {

    static final String ATTRIBUTE = "nimbo.grantScope";
    static final String NO_REQUEST = "sem-requisicao";
    private static final SecureRandom RANDOM = new SecureRandom();

    /** Returns the current session scope, generating one if needed. */
    public String current() {
        HttpServletRequest request = currentRequest();
        if (request == null) {
            return NO_REQUEST;
        }
        HttpSession session = request.getSession(false);
        if (session == null) {
            // With no session there is nothing to verify later, so use a fresh value that cannot be
            // reused.
            return random();
        }
        synchronized (this) {
            Object scope = session.getAttribute(ATTRIBUTE);
            if (scope instanceof String text) {
                return text;
            }
            String fresh = random();
            session.setAttribute(ATTRIBUTE, fresh);
            return fresh;
        }
    }

    /** Called on login to invalidate authorizations and challenges requested before it. */
    public static void renew(HttpSession session) {
        session.setAttribute(ATTRIBUTE, random());
    }

    private static HttpServletRequest currentRequest() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        return attributes instanceof ServletRequestAttributes servlet ? servlet.getRequest() : null;
    }

    private static String random() {
        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
