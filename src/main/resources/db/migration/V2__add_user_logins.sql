-- Login das contas de teste. Migração só aditiva: nenhuma tabela ou linha existente muda.
-- Contas criadas antes desta versão (e os destinatários de exemplo) ficam sem login: continuam no
-- banco, com saldo e extrato, mas ninguém entra nelas nem as "reivindica" sabendo o UUID.

create table user_logins (
    user_id       uuid         primary key,
    -- Cada login é dono de exatamente uma conta, e cada conta tem no máximo um login.
    account_id    uuid         not null references accounts (account_id),
    -- E-mail fictício já normalizado (minúsculas, sem espaços) no domínio reservado @nimbo.test.
    email         varchar(80)  not null
        check (email = lower(email) and email like '%_@nimbo.test'),
    -- Hash BCrypt no formato do PasswordEncoder do Spring ({bcrypt}$2a$...). Nunca a senha em texto.
    password_hash varchar(100) not null check (password_hash like '{bcrypt}$2%'),
    created_at    timestamptz  not null,
    constraint user_logins_email_unique unique (email),
    constraint user_logins_account_unique unique (account_id)
);
