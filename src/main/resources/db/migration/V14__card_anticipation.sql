-- Preserve nominal invoice debt and record the discounted cash settlement separately.
alter table ledger_entries drop constraint ledger_entries_type_check;
alter table ledger_entries add constraint ledger_entries_type_check
    check (type in ('INITIAL_BALANCE', 'DEPOSIT', 'WITHDRAWAL', 'TRANSFER_OUT', 'TRANSFER_IN',
                    'LOAN_DISBURSEMENT', 'LOAN_REPAYMENT', 'CARD_PAYMENT', 'RESERVE_SAVE', 'RESERVE_REDEEM',
                    'CARD_ANTICIPATION'));

create table credit_card_anticipation_quotes (
    account_id uuid not null references credit_cards(account_id),
    quote_id uuid not null,
    quote_json text not null,
    expires_at timestamptz not null,
    primary key (account_id, quote_id)
);
create table credit_card_anticipations (
    account_id uuid not null,
    quote_id uuid not null,
    transaction_id uuid not null,
    paid_on date not null,
    primary key (account_id, quote_id),
    foreign key (account_id, quote_id) references credit_card_anticipation_quotes(account_id, quote_id),
    foreign key (account_id, transaction_id) references ledger_entries(account_id, transaction_id),
    unique (account_id, transaction_id)
);
create table credit_card_anticipation_lines (
    account_id uuid not null,
    quote_id uuid not null,
    purchase_id uuid not null,
    installment_number integer not null,
    nominal_cents integer not null check (nominal_cents > 0),
    discount_cents integer not null check (discount_cents >= 0 and discount_cents < nominal_cents),
    primary key (account_id, quote_id, purchase_id, installment_number),
    foreign key (account_id, quote_id) references credit_card_anticipations(account_id, quote_id),
    foreign key (purchase_id, installment_number) references credit_card_installments(purchase_id, installment_number)
);
create index credit_anticipation_line_lookup_idx
    on credit_card_anticipation_lines(account_id, purchase_id, installment_number);
