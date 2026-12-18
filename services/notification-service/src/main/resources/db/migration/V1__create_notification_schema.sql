-- Whom to write to about an order. Personal data, deleted after 180 days.
create table order_contacts (
    order_id      uuid primary key,
    order_number  text not null,
    email         text not null,
    created_at    timestamptz not null default now()
);
create index order_contacts_age_idx on order_contacts (created_at);

-- One row per email. There is no foreign key to the contact, because the events of payments and
-- shipments can arrive before the one that announces the order.
create table notifications (
    id               uuid primary key,
    order_id         uuid not null,
    type             text not null,
    -- Values for the text, such as an amount or a tracking number.
    details          jsonb not null,
    status           text not null default 'PENDING' check (status in ('PENDING', 'SENT', 'FAILED')),
    attempts         integer not null default 0,
    next_attempt_at  timestamptz not null default now(),
    last_error       text,
    correlation_id   uuid not null,
    created_at       timestamptz not null default now(),
    sent_at          timestamptz,
    -- Services can repeat an event with a new ID. The customer must still get one email.
    unique (order_id, type)
);
create index notifications_due_idx on notifications (next_attempt_at) where status = 'PENDING';
create index notifications_list_idx on notifications (created_at desc, id);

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

create table processed_messages (
    consumer      text not null,
    event_id      uuid not null,
    processed_at  timestamptz not null default now(),
    primary key (consumer, event_id)
);
create index processed_messages_age_idx on processed_messages (processed_at);
