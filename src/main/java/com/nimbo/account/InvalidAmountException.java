package com.nimbo.account;

/** Valor ausente, zero ou negativo (HTTP 400). */
public class InvalidAmountException extends RuntimeException {
    public InvalidAmountException(String message) {
        super(message);
    }
}
