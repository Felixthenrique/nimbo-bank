-- Módulo de crédito fictício. Uma trava na conta serializa as operações relacionadas.
alter table ledger_entries drop constraint ledger_entries_type_check;
alter table ledger_entries add constraint ledger_entries_type_check
    check (type in ('INITIAL_BALANCE', 'DEPOSIT', 'WITHDRAWAL', 'TRANSFER_OUT', 'TRANSFER_IN',
                    'LOAN_DISBURSEMENT', 'LOAN_REPAYMENT', 'CARD_PAYMENT'));

create table credit_cards (
    account_id uuid primary key references accounts(account_id),
    card_id uuid not null unique,
    issued_at timestamptz not null,
    limit_cents integer not null check (limit_cents > 0)
);
create table credit_card_purchases (
    purchase_id uuid primary key,
    account_id uuid not null references credit_cards(account_id),
    merchant varchar(100) not null,
    amount_cents integer not null check (amount_cents > 0),
    installment_count integer not null check (installment_count between 1 and 12),
    purchased_at timestamptz not null
);
create table credit_card_installments (
    purchase_id uuid not null references credit_card_purchases(purchase_id),
    installment_number integer not null check (installment_number between 1 and 12),
    due_month date not null check (extract(day from due_month) = 1),
    amount_cents integer not null check (amount_cents > 0),
    primary key (purchase_id, installment_number)
);
create table credit_card_payments (
    payment_id uuid primary key,
    account_id uuid not null references credit_cards(account_id),
    due_month date not null check (extract(day from due_month) = 1),
    amount_cents integer not null check (amount_cents > 0),
    paid_on date not null,
    transaction_id uuid not null,
    foreign key (account_id, transaction_id) references ledger_entries(account_id, transaction_id),
    unique (account_id, transaction_id)
);
create index credit_purchase_account_idx on credit_card_purchases(account_id);
create index credit_card_payments_month_idx on credit_card_payments(account_id,due_month);
create table credit_loan_quotes (
    quote_id uuid primary key,
    account_id uuid not null references accounts(account_id),
    principal_cents integer not null check (principal_cents > 0),
    months integer not null check (months between 3 and 24),
    rate_bps integer not null check (rate_bps > 0),
    installment_cents integer not null check (installment_cents > 0),
    total_cents integer not null check (total_cents >= principal_cents),
    expires_at timestamptz not null
);
create table credit_loans (
    loan_id uuid primary key,
    quote_id uuid not null unique references credit_loan_quotes(quote_id),
    account_id uuid not null references accounts(account_id),
    principal_cents integer not null check (principal_cents > 0),
    rate_bps integer not null check (rate_bps > 0),
    months integer not null check (months between 3 and 24),
    monthly_installment_cents integer not null,
    total_cents integer not null check (total_cents >= principal_cents),
    contracted_at timestamptz not null,
    transaction_id uuid not null,
    foreign key(account_id,transaction_id) references ledger_entries(account_id,transaction_id)
);
create index credit_loans_account_idx on credit_loans(account_id);
create table credit_loan_installments (
    loan_id uuid not null references credit_loans(loan_id),
    installment_number integer not null check (installment_number between 1 and 24),
    due_on date not null,
    amount_cents integer not null check (amount_cents > 0),
    paid_on date,
    payment_transaction_id uuid,
    primary key(loan_id,installment_number),
    check ((paid_on is null) = (payment_transaction_id is null))
);
-- Respostas de mutações sem extrato (compras/abertura de cartão) também são reaproveitáveis.
create table credit_idempotency (
    account_id uuid not null references accounts(account_id),
    idempotency_key uuid not null,
    request_hash varchar(64) not null,
    response_json text not null,
    primary key(account_id,idempotency_key)
);
