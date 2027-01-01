package com.nimbo.pix;

import org.springframework.http.HttpStatus;

/**
 * Simulated Pix error. The code is stable for the frontend; the message is intended for debugging.
 */
public class PixException extends RuntimeException {

    public enum Code {
        INVALID_PIX_KEY(HttpStatus.BAD_REQUEST),
        AMBIGUOUS_PIX_KEY(HttpStatus.BAD_REQUEST),
        INVALID_DESCRIPTION(HttpStatus.BAD_REQUEST),
        // The transfer request omitted the keyId returned by recipient lookup.
        PIX_KEY_ID_REQUIRED(HttpStatus.BAD_REQUEST),
        PIX_KEY_NOT_FOUND(HttpStatus.NOT_FOUND),
        PIX_KEY_ALREADY_REGISTERED(HttpStatus.CONFLICT),
        // The key was removed or registered again between lookup and confirmation.
        PIX_KEY_CHANGED(HttpStatus.CONFLICT),
        PIX_KEY_LIMIT_REACHED(HttpStatus.UNPROCESSABLE_ENTITY),
        DEMO_RECIPIENT_LIMIT_REACHED(HttpStatus.TOO_MANY_REQUESTS),
        TEMPORARY_DEMO_RANDOM_KEY_ONLY(HttpStatus.UNPROCESSABLE_ENTITY);

        private final HttpStatus status;

        Code(HttpStatus status) {
            this.status = status;
        }

        public HttpStatus status() {
            return status;
        }
    }

    private final Code code;

    public PixException(Code code, String message) {
        super(message);
        this.code = code;
    }

    public Code getCode() {
        return code;
    }
}
