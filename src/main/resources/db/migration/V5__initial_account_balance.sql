-- O lançamento inicial é uma entrada própria e não altera o histórico de contas antigas.
alter table ledger_entries drop constraint ledger_entries_type_check;
alter table ledger_entries add constraint ledger_entries_type_check
    check (type in ('INITIAL_BALANCE', 'DEPOSIT', 'WITHDRAWAL', 'TRANSFER_OUT', 'TRANSFER_IN'));

-- Mesmo que a lógica de cadastro seja alterada no futuro, o banco impede dois saldos iniciais.
create unique index ledger_entries_initial_balance_once
    on ledger_entries (account_id) where type = 'INITIAL_BALANCE';
