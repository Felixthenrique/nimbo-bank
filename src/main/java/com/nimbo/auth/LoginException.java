package com.nimbo.auth;

import org.springframework.http.HttpStatus;

/**
 * Erro do cadastro ou do login. As mensagens nunca incluem a senha nem dizem se um e-mail tem
 * conta: no login, e-mail desconhecido e senha errada dão o mesmo INVALID_CREDENTIALS.
 */
public class LoginException extends RuntimeException {

    public enum Code {
        INVALID_EMAIL(HttpStatus.BAD_REQUEST),
        INVALID_NAME(HttpStatus.BAD_REQUEST),
        INVALID_PASSWORD(HttpStatus.BAD_REQUEST),
        PASSWORD_CONFIRMATION_MISMATCH(HttpStatus.BAD_REQUEST),
        // E-mail já usado. Sem verificação de e-mail, o cadastro não tem como esconder isso.
        REGISTRATION_REJECTED(HttpStatus.CONFLICT),
        INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED),
        LOGIN_THROTTLED(HttpStatus.TOO_MANY_REQUESTS),
        REGISTRATION_THROTTLED(HttpStatus.TOO_MANY_REQUESTS);

        private final HttpStatus status;

        Code(HttpStatus status) {
            this.status = status;
        }

        public HttpStatus status() {
            return status;
        }
    }

    private final Code code;
    private final Long retryAfterSeconds;

    public LoginException(Code code, String message) {
        this(code, message, null);
    }

    public LoginException(Code code, String message, Long retryAfterSeconds) {
        super(message);
        this.code = code;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public Code getCode() {
        return code;
    }

    /** Segundos até liberar de novo, quando o erro é de limite de tentativas. */
    public Long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
