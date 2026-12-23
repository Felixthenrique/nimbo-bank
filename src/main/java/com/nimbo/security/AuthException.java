package com.nimbo.security;

import java.util.Map;

import org.springframework.http.HttpStatus;

/**
 * Erro da confirmação de movimentações. O código é estável para o frontend; as mensagens
 * nunca incluem o PIN, o token ou dados da credencial.
 */
public class AuthException extends RuntimeException {

    public enum Code {
        INVALID_OPERATION(HttpStatus.BAD_REQUEST),
        INVALID_PIN_FORMAT(HttpStatus.BAD_REQUEST),
        WEAK_PIN(HttpStatus.BAD_REQUEST),
        PIN_CONFIRMATION_MISMATCH(HttpStatus.BAD_REQUEST),
        PIN_NOT_CONFIGURED(HttpStatus.CONFLICT),
        PIN_ALREADY_CONFIGURED(HttpStatus.CONFLICT),
        PIN_INCORRECT(HttpStatus.FORBIDDEN),
        PIN_LOCKED(HttpStatus.TOO_MANY_REQUESTS),
        // Saída de dinheiro sem o cabeçalho de autorização.
        AUTHORIZATION_REQUIRED(HttpStatus.UNAUTHORIZED),
        AUTHORIZATION_INVALID(HttpStatus.FORBIDDEN),
        AUTHORIZATION_EXPIRED(HttpStatus.FORBIDDEN),
        AUTHORIZATION_ALREADY_USED(HttpStatus.FORBIDDEN),
        // Token válido, mas emitido para outra movimentação (outro valor, destino, conta...).
        AUTHORIZATION_MISMATCH(HttpStatus.FORBIDDEN),
        WEBAUTHN_DISABLED(HttpStatus.CONFLICT),
        WEBAUTHN_NOT_REGISTERED(HttpStatus.CONFLICT),
        WEBAUTHN_CHALLENGE_INVALID(HttpStatus.FORBIDDEN),
        WEBAUTHN_FAILED(HttpStatus.FORBIDDEN),
        WEBAUTHN_CREDENTIAL_NOT_FOUND(HttpStatus.NOT_FOUND);

        private final HttpStatus status;

        Code(HttpStatus status) {
            this.status = status;
        }

        public HttpStatus status() {
            return status;
        }
    }

    private final Code code;
    private final Map<String, Object> properties;

    public AuthException(Code code, String message) {
        this(code, message, Map.of());
    }

    public AuthException(Code code, String message, Map<String, Object> properties) {
        super(message);
        this.code = code;
        this.properties = Map.copyOf(properties);
    }

    public Code getCode() {
        return code;
    }

    /** Dados extras do problema, como tentativas restantes ou segundos até o desbloqueio. */
    public Map<String, Object> getProperties() {
        return properties;
    }
}
