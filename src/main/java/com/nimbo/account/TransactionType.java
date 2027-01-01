package com.nimbo.account;

/** Entry type relative to the account being queried. */
public enum TransactionType {
    INITIAL_BALANCE,
    DEPOSIT,
    WITHDRAWAL,
    TRANSFER_OUT,
    TRANSFER_IN,
    LOAN_DISBURSEMENT,
    LOAN_REPAYMENT,
    CARD_PAYMENT,
    CARD_ANTICIPATION,
    RESERVE_SAVE,
    RESERVE_REDEEM
}
