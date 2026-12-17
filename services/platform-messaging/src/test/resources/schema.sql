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

create table effects (order_id uuid not null);
