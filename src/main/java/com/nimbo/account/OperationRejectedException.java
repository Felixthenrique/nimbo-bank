package com.nimbo.account;

/**
 * Operation rejected by a business rule (HTTP 422). The error code lets the frontend distinguish
 * the reason without relying on message text.
 */
public class OperationRejectedException extends RuntimeException {

    public enum Reason {
        INSUFFICIENT_FUNDS,
        INSUFFICIENT_RESERVE,
        SELF_TRANSFER,
        TEST_CREDIT_DISABLED,
        BALANCE_LIMIT_EXCEEDED,
        TEMPORARY_DEMO_ISOLATION
    }

    private final Reason reason;

    public OperationRejectedException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason getReason() {
        return reason;
    }
}
