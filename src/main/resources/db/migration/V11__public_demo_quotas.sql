-- Public demo capacity counters contain only scopes, UTC days, and counts (no visitor IP or credentials).
-- Updated transactionally with account creation to bound persistent data growth across restarts.
create table public_demo_quota (
    scope varchar(80) not null,
    bucket date not null,
    used_count integer not null check (used_count > 0),
    primary key (scope, bucket)
);
