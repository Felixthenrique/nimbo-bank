-- Uma chave por conta e intenção de movimentação, com resposta persistida.
create table movement_idempotency (
    account_id uuid not null references accounts(account_id),
    idempotency_key uuid not null,
    request_hash varchar(64) not null,
    response_json text not null,
    transaction_id uuid not null,
    primary key (account_id, idempotency_key),
    foreign key (account_id, transaction_id) references ledger_entries(account_id, transaction_id)
);
