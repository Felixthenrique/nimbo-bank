-- A reserve is an internal partition of the account balance, not an investment.
alter table accounts add column reserve_cents integer not null default 0 check (reserve_cents >= 0);
alter table ledger_entries drop constraint ledger_entries_type_check;
alter table ledger_entries add constraint ledger_entries_type_check
    check (type in ('INITIAL_BALANCE', 'DEPOSIT', 'WITHDRAWAL', 'TRANSFER_OUT', 'TRANSFER_IN',
                    'LOAN_DISBURSEMENT', 'LOAN_REPAYMENT', 'CARD_PAYMENT', 'RESERVE_SAVE', 'RESERVE_REDEEM'));
