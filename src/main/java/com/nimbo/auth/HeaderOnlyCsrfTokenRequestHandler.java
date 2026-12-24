package com.nimbo.auth;

import java.util.function.Supplier;

import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * O tratamento padrão do Spring Security 6.5 (token mascarado a cada resposta, contra BREACH), mas
 * lendo o token só do cabeçalho. O padrão também aceitaria o parâmetro {@code _csrf}, inclusive na
 * URL; a API JSON não precisa disso e assim o token nunca vai parar em URL ou log de acesso.
 */
final class HeaderOnlyCsrfTokenRequestHandler implements CsrfTokenRequestHandler {

    private final XorCsrfTokenRequestAttributeHandler delegate = new XorCsrfTokenRequestAttributeHandler();

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, Supplier<CsrfToken> csrfToken) {
        delegate.handle(request, response, csrfToken);
    }

    @Override
    public String resolveCsrfTokenValue(HttpServletRequest request, CsrfToken csrfToken) {
        if (request.getHeader(csrfToken.getHeaderName()) == null) {
            return null;
        }
        // Com o cabeçalho presente, o padrão lê o cabeçalho (antes do parâmetro) e desfaz a máscara.
        return delegate.resolveCsrfTokenValue(request, csrfToken);
    }
}
