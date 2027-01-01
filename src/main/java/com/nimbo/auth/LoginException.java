package com.nimbo.auth;

import org.springframework.http.HttpStatus;

/**
 * Registration or login error. Messages never include passwords or reveal whether an email has an
 * account: unknown email and incorrect password both return INVALID_CREDENTIALS at login.
 */
public class LoginException extends RuntimeException {

    public enum Code {
        INVALID_EMAIL(HttpStatus.BAD_REQUEST),
        INVALID_NAME(HttpStatus.BAD_REQUEST),
        INVALID_PASSWORD(HttpStatus.BAD_REQUEST),
        PASSWORD_CONFIRMATION_MISMATCH(HttpStatus.BAD_REQUEST),
        // Email already in use. Registration cannot conceal this without email verification.
        REGISTRATION_REJECTED(HttpStatus.CONFLICT),
        INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED),
        LOGIN_THROTTLED(HttpStatus.TOO_MANY_REQUESTS),
        REGISTRATION_THROTTLED(HttpStatus.TOO_MANY_REQUESTS),
        DEMO_CAPACITY_REACHED(HttpStatus.TOO_MANY_REQUESTS),
        EXISTING_SESSION(HttpStatus.CONFLICT);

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

    /** Seconds until another attempt is allowed when the rate limit is reached. */
    public Long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
