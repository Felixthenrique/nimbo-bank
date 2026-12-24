-- Novos endereços internos usam @nimbo.com. Os cadastros anteriores @nimbo.test continuam válidos.
-- Nenhum endereço é usado para enviar e-mail; é apenas o identificador do login.
alter table user_logins drop constraint user_logins_email_check;
alter table user_logins add constraint user_logins_email_check
    check (email = lower(email) and (email like '%_@nimbo.com' or email like '%_@nimbo.test'));
