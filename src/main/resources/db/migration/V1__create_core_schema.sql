-- Esquema inicial do Nimbo. As migrações do Flyway são a única fonte do esquema:
-- o Hibernate só confere (ddl-auto=validate) e nunca cria nem altera tabelas.
-- Valores em centavos usam integer, o mesmo limite do int do Java (2.147.483.647).

create table accounts (
    account_id    uuid         primary key,
    holder_name   varchar(120) not null check (length(btrim(holder_name)) > 0),
    balance_cents integer      not null check (balance_cents >= 0)
);

-- Extrato: um lançamento por conta afetada, nunca alterado depois de gravado.
-- entry_id cresce na ordem de gravação; como cada conta é travada (FOR UPDATE) até o commit,
-- os lançamentos de uma conta ficam na mesma ordem em que o saldo mudou.
create table ledger_entries (
    entry_id                bigint       generated always as identity primary key,
    account_id              uuid         not null references accounts (account_id),
    -- Os dois lados de uma transferência compartilham o mesmo transaction_id.
    transaction_id          uuid         not null,
    type                    varchar(20)  not null
        check (type in ('DEPOSIT', 'WITHDRAWAL', 'TRANSFER_OUT', 'TRANSFER_IN')),
    amount_cents            integer      not null check (amount_cents > 0),
    balance_after_cents     integer      not null check (balance_after_cents >= 0),
    -- Guardado sempre nas transferências; a API só o mostra quando não houve chave Pix.
    counterparty_account_id uuid         references accounts (account_id),
    -- Cópias do momento da operação: o extrato não muda se a chave for removida depois.
    counterparty_name       varchar(120),
    pix_key_type            varchar(10)  check (pix_key_type in ('EMAIL', 'CPF', 'PHONE', 'RANDOM')),
    pix_key                 varchar(77),
    description             varchar(140),
    occurred_at             timestamptz  not null,
    constraint ledger_entries_one_side_per_account unique (account_id, transaction_id),
    constraint ledger_entries_transfer_has_counterparty check (
        (type in ('TRANSFER_OUT', 'TRANSFER_IN')) = (counterparty_account_id is not null)
        and (counterparty_account_id is null) = (counterparty_name is null)
        and counterparty_account_id is distinct from account_id),
    constraint ledger_entries_pix_key_complete check ((pix_key is null) = (pix_key_type is null))
);

create index ledger_entries_statement_idx on ledger_entries (account_id, entry_id);

-- Chaves Pix simuladas. O valor canônico é único no banco inteiro; key_id muda a cada cadastro.
create table pix_keys (
    key_id     uuid        primary key,
    account_id uuid        not null references accounts (account_id),
    type       varchar(10) not null check (type in ('EMAIL', 'CPF', 'PHONE', 'RANDOM')),
    key_value  varchar(77) not null,
    created_at timestamptz not null,
    constraint pix_keys_value_unique unique (key_value)
);

create index pix_keys_account_idx on pix_keys (account_id);

-- PIN de movimentação: só salt, iterações e hash PBKDF2. O PIN em texto nunca chega aqui.
-- As tentativas falhas e o bloqueio ficam gravados para sobreviver a reinícios.
create table pin_credentials (
    account_id      uuid        primary key references accounts (account_id),
    salt            bytea       not null check (length(salt) = 16),
    iterations      integer     not null check (iterations >= 1000),
    pin_hash        bytea       not null check (length(pin_hash) = 32),
    failed_attempts integer     not null default 0 check (failed_attempts >= 0),
    locked_until    timestamptz
);

-- WebAuthn: user handle aleatório por conta (sem dados pessoais) e as chaves públicas
-- registradas. Nada aqui é segredo: a chave privada nunca sai do aparelho.
create table webauthn_user_handles (
    account_id  uuid  primary key references accounts (account_id),
    user_handle bytea not null,
    constraint webauthn_user_handles_unique unique (user_handle)
);

create table webauthn_credentials (
    -- ID da credencial em base64url, como aparece na API.
    credential_id   varchar(1400) primary key,
    account_id      uuid          not null references webauthn_user_handles (account_id),
    public_key_cose bytea         not null,
    signature_count bigint        not null check (signature_count >= 0),
    created_at      timestamptz   not null
);

create index webauthn_credentials_account_idx on webauthn_credentials (account_id);
