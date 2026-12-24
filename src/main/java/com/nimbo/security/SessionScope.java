package com.nimbo.security;

import java.security.SecureRandom;
import java.util.Base64;

import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

/**
 * Escopo aleatório da sessão de login, usado para prender tokens de movimentação e desafios
 * WebAuthn à sessão que os pediu. Fica num atributo da HttpSession: some no logout ou na
 * expiração e é sorteado de novo a cada login ({@link #renew}).
 *
 * <p>Não é segredo enviado ao navegador; só é comparado no servidor. Fora de uma requisição (testes
 * de unidade), vale um escopo fixo, que nunca coincide com o de uma sessão real.
 */
@Component
public class SessionScope {

    static final String ATTRIBUTE = "nimbo.grantScope";
    static final String NO_REQUEST = "sem-requisicao";
    private static final SecureRandom RANDOM = new SecureRandom();

    /** Escopo da sessão atual; cria um se a sessão ainda não tiver. */
    public String current() {
        HttpServletRequest request = currentRequest();
        if (request == null) {
            return NO_REQUEST;
        }
        HttpSession session = request.getSession(false);
        if (session == null) {
            // Sem sessão não há como conferir depois: um valor novo que nada mais vai repetir.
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

    /** Chamado no login: autorizações e desafios pedidos antes deixam de valer nesta sessão. */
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
