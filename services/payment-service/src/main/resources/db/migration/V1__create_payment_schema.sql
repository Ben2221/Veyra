-- One payment per order. Several attempts to pay happen inside it, at the provider.
create table payments (
    id                   uuid primary key,
    order_id             uuid not null unique,
    customer_id          uuid,
    amount_minor         bigint check (amount_minor >= 0),
    currency             text check (currency ~ '^[A-Z]{3}$'),
    status               text not null check (status in ('REQUESTED', 'OPEN', 'SUCCEEDED', 'FAILED')),
    provider             text,
    provider_payment_id  text unique,
    client_secret        text,
    checkout_url         text,
    pay_before           timestamptz,
    -- Set while the provider is asked to cancel. It decides, so the status does not change yet.
    cancel_reason        text check (cancel_reason in ('EXPIRED', 'ORDER_CANCELLED')),
    failure_reason       text check (failure_reason in
        ('ATTEMPTS_EXHAUSTED', 'EXPIRED', 'CANCELLED', 'PROVIDER_REJECTED')),
    paid_at              timestamptz,
    correlation_id       uuid not null,
    -- When to contact the provider next. Null once the status is final.
    next_action_at       timestamptz,
    attempts             integer not null default 0,
    created_at           timestamptz not null default now(),
    updated_at           timestamptz not null default now(),
    -- Only a payment that was cancelled before it was requested has no amount.
    check (status = 'FAILED' or (customer_id is not null and amount_minor is not null and currency is not null)),
    check ((status = 'FAILED') = (failure_reason is not null)),
    check ((status = 'SUCCEEDED') = (paid_at is not null))
);
create index payments_next_action_idx on payments (next_action_at) where next_action_at is not null;
create index payments_list_idx on payments (created_at desc, id);

-- Append-only: what the provider reported.
create table payment_transactions (
    id           uuid primary key,
    payment_id   uuid not null references payments (id),
    type         text not null check (type in ('CREATE', 'ATTEMPT', 'CAPTURE', 'CANCEL', 'REFUND')),
    outcome      text not null check (outcome in ('SUCCEEDED', 'FAILED')),
    detail       text,
    occurred_at  timestamptz not null default now()
);
create index payment_transactions_payment_idx on payment_transactions (payment_id, occurred_at);

-- The ID comes from the caller, so a repeated request finds the existing refund.
create table refunds (
    id                  uuid primary key,
    payment_id          uuid not null references payments (id),
    amount_minor        bigint not null check (amount_minor >= 0),
    reason              text not null,
    status              text not null check (status in ('REQUESTED', 'INITIATED', 'COMPLETED', 'FAILED')),
    -- The provider recognises a repeated request by it.
    provider_key        uuid not null unique,
    provider_refund_id  text unique,
    failure_reason      text,
    -- The operator's reference if the refund was made outside Veyra.
    manual_reference    text,
    next_action_at      timestamptz,
    attempts            integer not null default 0,
    created_at          timestamptz not null default now(),
    updated_at          timestamptz not null default now()
);
create index refunds_payment_idx on refunds (payment_id);
create index refunds_next_action_idx on refunds (next_action_at) where next_action_at is not null;

create table webhook_events (
    provider           text not null,
    provider_event_id  text not null,
    payload            jsonb not null,
    received_at        timestamptz not null default now(),
    processed_at       timestamptz,
    attempts           integer not null default 0,
    retry_at           timestamptz not null default now(),
    -- Set when processing is given up, which raises an alert.
    failed_at          timestamptz,
    primary key (provider, provider_event_id)
);
create index webhook_events_waiting_idx on webhook_events (retry_at)
    where processed_at is null and failed_at is null;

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

create table outbox_messages (
    id             bigint generated always as identity primary key,
    event_id       uuid not null unique,
    topic          text not null,
    partition_key  text not null,
    envelope       jsonb not null,
    traceparent    text,
    attempts       integer not null default 0,
    created_at     timestamptz not null default now(),
    published_at   timestamptz,
    parked_at      timestamptz
);
create index outbox_messages_waiting_idx on outbox_messages (id) where published_at is null;

create table processed_messages (
    consumer      text not null,
    event_id      uuid not null,
    processed_at  timestamptz not null default now(),
    primary key (consumer, event_id)
);
create index processed_messages_age_idx on processed_messages (processed_at);
