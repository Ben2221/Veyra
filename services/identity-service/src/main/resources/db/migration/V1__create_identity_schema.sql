create table users (
    id              uuid primary key,
    email           text not null,
    password_hash   text not null,
    full_name       text not null,
    failed_logins   integer not null default 0 check (failed_logins >= 0),
    locked_until    timestamptz,
    created_at      timestamptz not null,
    updated_at      timestamptz not null,
    version         bigint not null,
    constraint users_email_is_lower_case check (email = lower(email))
);
create unique index users_email_key on users (email);
create index users_created_at_idx on users (created_at desc);

create table user_roles (
    user_id uuid not null references users (id),
    role    text not null check (role in ('CUSTOMER', 'ADMIN', 'WAREHOUSE_MANAGER')),
    primary key (user_id, role)
);

-- One row per login. Locking this row serialises refresh and revocation.
create table sessions (
    id          uuid primary key,
    user_id     uuid not null references users (id),
    created_at  timestamptz not null default now(),
    expires_at  timestamptz not null,
    revoked_at  timestamptz,
    revoked_for text check (revoked_for in ('LOGOUT', 'TOKEN_REUSE', 'PASSWORD_CHANGE')),
    check ((revoked_at is null) = (revoked_for is null))
);
create index sessions_user_id_idx on sessions (user_id) where revoked_at is null;
create index sessions_expires_at_idx on sessions (expires_at);

-- Each refresh adds a row. Only the SHA-256 hash of a token is stored.
create table refresh_tokens (
    id          uuid primary key,
    session_id  uuid not null references sessions (id) on delete cascade,
    token_hash  text not null unique,
    created_at  timestamptz not null default now(),
    replaced_at timestamptz
);
create index refresh_tokens_session_id_idx on refresh_tokens (session_id);

create table audit_log (
    id             uuid primary key,
    actor_id       uuid,
    action         text not null,
    target_id      uuid,
    details        jsonb not null,
    correlation_id text,
    occurred_at    timestamptz not null default now()
);
create index audit_log_target_idx on audit_log (target_id, occurred_at desc);
