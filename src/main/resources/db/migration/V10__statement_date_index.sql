-- Support account-scoped date-range queries without scanning other accounts.
create index ledger_entries_account_date_idx on ledger_entries(account_id,occurred_at,entry_id);
