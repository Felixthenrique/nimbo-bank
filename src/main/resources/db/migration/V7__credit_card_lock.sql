-- O bloqueio voluntário impede novas compras sem alterar o limite ou apagar a dívida.
alter table credit_cards add column locked boolean not null default false;
