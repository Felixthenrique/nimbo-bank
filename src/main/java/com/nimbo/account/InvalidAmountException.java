package com.nimbo.account;

/** Missing, zero, or negative amount (HTTP 400). */
public class InvalidAmountException extends RuntimeException {
    public InvalidAmountException(String message) {
        super(message);
    }
}
