package com.nimbo.account;

/** Tipo de lançamento em relação à conta consultada. */
public enum TransactionType {
    INITIAL_BALANCE,
    DEPOSIT,
    WITHDRAWAL,
    TRANSFER_OUT,
    TRANSFER_IN,
    LOAN_DISBURSEMENT,
    LOAN_REPAYMENT,
    CARD_PAYMENT
}
