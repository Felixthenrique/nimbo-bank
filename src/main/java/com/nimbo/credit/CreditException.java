package com.nimbo.credit;

import org.springframework.http.HttpStatus;

public final class CreditException extends RuntimeException {
    private final String code;
    private final HttpStatus status;

    CreditException(String code, HttpStatus status, String message) {
        super(message);
        this.code = code;
        this.status = status;
    }

    public String code() {
        return code;
    }

    public HttpStatus status() {
        return status;
    }

    static CreditException invalid(String message) {
        return new CreditException("CREDIT_INVALID_REQUEST", HttpStatus.BAD_REQUEST, message);
    }

    static CreditException denied(String message) {
        return new CreditException("CREDIT_DECLINED", HttpStatus.UNPROCESSABLE_ENTITY, message);
    }

    static CreditException missing(String message) {
        return new CreditException("CREDIT_NOT_FOUND", HttpStatus.NOT_FOUND, message);
    }

    static CreditException catalogUnavailable() {
        return new CreditException(
                "CREDIT_CATALOG_UNAVAILABLE",
                HttpStatus.UNPROCESSABLE_ENTITY,
                "No catalog purchase fits the available card limit.");
    }

    static CreditException conflict(String message) {
        return new CreditException("CREDIT_CONFLICT", HttpStatus.CONFLICT, message);
    }
}
