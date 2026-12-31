-- Temporary demonstrations have no sign-in credentials. Their account group
-- is retained for ledger integrity but cannot be accessed after absolute expiry.
create table temporary_demo_accounts (
    account_id uuid primary key references accounts(account_id),
    demo_id uuid not null references accounts(account_id),
    expires_at timestamptz not null
);
create index temporary_demo_accounts_group_idx on temporary_demo_accounts(demo_id);
