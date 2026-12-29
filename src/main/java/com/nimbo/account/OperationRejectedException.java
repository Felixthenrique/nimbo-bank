package com.nimbo.account;

/**
 * Operação recusada por uma regra de negócio (HTTP 422). O código do erro ajuda o frontend
 * a identificar o motivo sem depender do texto da mensagem.
 */
public class OperationRejectedException extends RuntimeException {

    public enum Reason {
        INSUFFICIENT_FUNDS,
        SELF_TRANSFER,
        TEST_CREDIT_DISABLED,
        BALANCE_LIMIT_EXCEEDED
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
